#include <linux/anon_inodes.h>
#include <linux/err.h>
#include <linux/fdtable.h>
#include <linux/file.h>
#include <linux/fs.h>
#include <linux/kprobes.h>
#include <linux/module.h>
#include <linux/mutex.h>
#include <linux/pid.h>
#include <linux/slab.h>
#include <linux/syscalls.h>
#include <linux/task_work.h>
#include <linux/uaccess.h>
#include <linux/version.h>
#include <linux/utsname.h> // utsname() and uts_sem

#include "uapi/supercall.h"
#include "supercall/internal.h"
#include "arch.h"
#include "util.h"
#include "klog.h" // IWYU pragma: keep
#include "manager/manager_identity.h"

#include "sulog/event.h"

uint32_t ksuver_override = 0;

#define KSU_DRIVER_PERMISSION_SU_SESSION (1UL << 0)

struct ksu_driver_context {
    unsigned long permissions;
};

struct ksu_install_fd_tw {
    struct callback_head cb;
    int __user *outp;
};

static int anon_ksu_release(struct inode *inode, struct file *filp)
{
    kfree(filp->private_data);
    pr_info("ksu fd released\n");
    return 0;
}

static long anon_ksu_ioctl(struct file *filp, unsigned int cmd, unsigned long arg)
{
    return ksu_supercall_handle_ioctl(filp, cmd, (void __user *)arg);
}

static const struct file_operations anon_ksu_fops = {
    .owner = THIS_MODULE,
    .unlocked_ioctl = anon_ksu_ioctl,
    .compat_ioctl = anon_ksu_ioctl,
    .release = anon_ksu_release,
};

static int ksu_install_fd_with_permissions(unsigned int fd_flags, unsigned long permissions)
{
    struct ksu_driver_context *context;
    struct file *filp;
    const char *name;
    int fd;

    context = kzalloc(sizeof(*context), GFP_KERNEL);
    if (!context)
        return -ENOMEM;

    context->permissions = permissions;
    name = permissions & KSU_DRIVER_PERMISSION_SU_SESSION ? "[ksu_driver_su]" : "[ksu_driver]";

    fd = get_unused_fd_flags(fd_flags);
    if (fd < 0) {
        pr_err("ksu_install_fd: failed to get unused fd\n");
        kfree(context);
        return fd;
    }

    filp = anon_inode_getfile(name, &anon_ksu_fops, context, O_RDWR);
    if (IS_ERR(filp)) {
        pr_err("ksu_install_fd: failed to create anon inode file\n");
        put_unused_fd(fd);
        kfree(context);
        return PTR_ERR(filp);
    }

    fd_install(fd, filp);
    pr_info("ksu fd installed: %d for pid %d\n", fd, current->pid);
    return fd;
}

int ksu_install_fd(void)
{
    return ksu_install_fd_with_permissions(O_CLOEXEC, 0);
}

int ksu_install_su_fd(void)
{
    // This descriptor must be installed after the exec into ksud.
    return ksu_install_fd_with_permissions(O_CLOEXEC, KSU_DRIVER_PERMISSION_SU_SESSION);
}

bool ksu_is_su_session_fd(const struct file *filp)
{
    const struct ksu_driver_context *context = filp->private_data;

    return context && (context->permissions & KSU_DRIVER_PERMISSION_SU_SESSION);
}

static void ksu_install_fd_tw_func(struct callback_head *cb)
{
    struct ksu_install_fd_tw *tw = container_of(cb, struct ksu_install_fd_tw, cb);
    int fd = ksu_install_fd();

    pr_info("[%d] install ksu fd: %d\n", current->pid, fd);
    if (copy_to_user(tw->outp, &fd, sizeof(fd))) {
        pr_err("install ksu fd reply err\n");
        ksu_close_fd(fd);
    }

    kfree(tw);
}

/* All reboot-magic commands run in task_work, never in the kprobe
 * pre-handler: kprobe context has preemption off, so copy_to/from_user,
 * strncpy_from_user and down_write(&uts_sem) there can fault/sleep.
 * task_work (TWA_RESUME) runs on the syscall-exit path in process context,
 * before userspace resumes, so the reply write is still visible to the
 * caller exactly as before. */
struct ksu_reboot_tw {
    struct callback_head cb;
    int magic2;
    unsigned int cmd;
    unsigned long arg4;
};

static DEFINE_MUTEX(ksu_spoof_uname_mutex);
static char ksu_original_release_buf[65];
static char ksu_original_version_buf[65];

static void ksu_reboot_tw_func(struct callback_head *cb)
{
    struct ksu_reboot_tw *tw = container_of(cb, struct ksu_reboot_tw, cb);
    unsigned int cmd = tw->cmd;
    unsigned long arg4 = tw->arg4;
    unsigned long reply = arg4;

    /* Re-check in process context: only root is allowed for these. */
    if (current_uid().val != 0)
        goto out;

    if (tw->magic2 == CHANGE_MANAGER_UID) {
        pr_info("sys_reboot: ksu_set_manager_appid to: %d\n", cmd);
        ksu_set_manager_appid(cmd);
        if (cmd == ksu_get_manager_appid()) {
            if (copy_to_user((void __user *)arg4, &reply, sizeof(reply)))
                pr_info("sys_reboot: reply fail\n");
        }
    } else if (tw->magic2 == GET_SULOG_DUMP_V2) {
        if (!ksu_sulog_handle_compat_dump((void __user *)arg4)) {
            if (copy_to_user((void __user *)arg4, &reply, sizeof(reply)))
                pr_info("sys_reboot: reply fail\n");
        }
    } else if (tw->magic2 == CHANGE_KSUVER) {
        pr_info("sys_reboot: ksu_change_ksuver to: %d\n", cmd);
        ksuver_override = cmd;
        if (copy_to_user((void __user *)arg4, &reply, sizeof(reply)))
            pr_info("sys_reboot: reply fail\n");
    } else if (tw->magic2 == CHANGE_SPOOF_UNAME) {
        char release_buf[65];
        char version_buf[65];
        void __user **ppptr = (void __user **)arg4;
        uint64_t u_pptr = 0;
        uint64_t u_ptr = 0;

        if (copy_from_user(&u_pptr, ppptr, sizeof(u_pptr)))
            goto out;
        if (copy_from_user(&u_ptr, (void __user *)u_pptr, sizeof(u_ptr)))
            goto out;
        if (strncpy_from_user(release_buf, (char __user *)u_ptr, sizeof(release_buf)) < 0)
            goto out;
        release_buf[sizeof(release_buf) - 1] = '\0';
        if (strncpy_from_user(version_buf, (char __user *)(u_ptr + strlen(release_buf) + 1),
                              sizeof(version_buf)) < 0)
            goto out;
        version_buf[sizeof(version_buf) - 1] = '\0';

        mutex_lock(&ksu_spoof_uname_mutex);
        if (ksu_original_release_buf[0] == '\0') {
            struct new_utsname *u_curr = utsname();

            strscpy(ksu_original_release_buf, u_curr->release, sizeof(ksu_original_release_buf));
            strscpy(ksu_original_version_buf, u_curr->version, sizeof(ksu_original_version_buf));
        }
        if (!strcmp(release_buf, "default") || !strcmp(version_buf, "default")) {
            memcpy(release_buf, ksu_original_release_buf, sizeof(release_buf));
            memcpy(version_buf, ksu_original_version_buf, sizeof(version_buf));
        }
        pr_info("sys_reboot: spoofing kernel to: %s - %s\n", release_buf, version_buf);
        down_write(&uts_sem);
        strscpy(utsname()->release, release_buf, sizeof(utsname()->release));
        strscpy(utsname()->version, version_buf, sizeof(utsname()->version));
        up_write(&uts_sem);
        mutex_unlock(&ksu_spoof_uname_mutex);

        if (copy_to_user((void __user *)arg4, &reply, sizeof(reply)))
            pr_info("sys_reboot: reply fail\n");
    }

out:
    module_put(THIS_MODULE);
    kfree(tw);
}

static int reboot_handler_pre(struct kprobe *p, struct pt_regs *regs)
{
    struct pt_regs *real_regs = PT_REAL_REGS(regs);
    int magic1 = (int)PT_REGS_SYSCALL_PARM1(real_regs);
    int magic2 = (int)PT_REGS_PARM2(real_regs);
    unsigned int cmd = (unsigned int)PT_REGS_PARM3(real_regs);
    unsigned long arg4 = (unsigned long)PT_REGS_SYSCALL_PARM4(real_regs);

    /* Check if this is a request to install KSU fd */
    if (magic1 == KSU_INSTALL_MAGIC1 && magic2 == KSU_INSTALL_MAGIC2) {
        struct ksu_install_fd_tw *tw;

        tw = kzalloc(sizeof(*tw), GFP_ATOMIC);
        if (!tw)
            return 0;

        tw->outp = (int __user *)arg4;
        tw->cb.func = ksu_install_fd_tw_func;

        if (task_work_add(current, &tw->cb, TWA_RESUME)) {
            kfree(tw);
            pr_warn("install fd add task_work failed\n");
        }
        return 0;
    }

    if (magic2 != CHANGE_MANAGER_UID && magic2 != GET_SULOG_DUMP_V2 &&
        magic2 != CHANGE_KSUVER && magic2 != CHANGE_SPOOF_UNAME)
        return 0;
    if (current_uid().val != 0)
        return 0;

    /* Defer: no user copy / sleeping lock in kprobe context (see above).
     * Hold a module reference so unload cannot free the callback. */
    if (!try_module_get(THIS_MODULE))
        return 0;
    struct ksu_reboot_tw *tw = kzalloc(sizeof(*tw), GFP_ATOMIC);

    if (!tw) {
        module_put(THIS_MODULE);
        return 0;
    }
    tw->magic2 = magic2;
    tw->cmd = cmd;
    tw->arg4 = arg4;
    tw->cb.func = ksu_reboot_tw_func;
    if (task_work_add(current, &tw->cb, TWA_RESUME)) {
        module_put(THIS_MODULE);
        kfree(tw);
        pr_warn("reboot command add task_work failed\n");
    }
    return 0;
}

static struct kprobe reboot_kp = {
    .symbol_name = REBOOT_SYMBOL,
    .pre_handler = reboot_handler_pre,
};

void __init ksu_supercalls_init(void)
{
    int rc;

    ksu_supercall_dump_commands();

    rc = register_kprobe(&reboot_kp);
    if (rc) {
        pr_err("reboot kprobe failed: %d\n", rc);
    } else {
        pr_info("reboot kprobe registered successfully\n");
    }
}

void __exit ksu_supercalls_exit(void)
{
    unregister_kprobe(&reboot_kp);
    ksu_supercall_cleanup_state();
}
