// SPDX-License-Identifier: GPL-2.0
/*
 * ksu_allow_gate.c - resolve KernelSU's allow predicate once, at load, and hand it to the layers.
 *
 * The address is resolved by NAME with symbol_get(), the same way ksu_umount_gate.c does it:
 * a weak import is emitted as a GOT entry that arm64's module relocator cannot handle (the
 * module then refuses to load at all), and resolving by name answers the environment question
 * directly - the symbol is exported or it is not.
 *
 * Two spellings are tried.  Resolution is symbol_get(), NOT a bare kallsyms address:
 * symbol_get() only returns EXPORT_SYMBOL'd functions and takes a reference on the owning
 * module, so kernelsu cannot be unloaded while the saved pointer is callable (the reference
 * is dropped in susfs_ksu_allow_gate_exit()).  A KernelSU that does not export the predicate
 * (or one loaded after this module) is not noticed until this module is reloaded and the
 * strict uid == 0 fallback applies meanwhile - a safe degradation, never a dangling call.
 */
#include <linux/kernel.h>
#include <linux/module.h>
#include <linux/types.h>

#include "ksu_allow_gate.h"
#include "susfs_log.h"

static const char *const ksu_allow_symbols[] = {
	"__ksu_is_allow_uid_for_current",
	"ksu_is_allow_uid_for_current",
};

/* Written once in init, read by every caller through susfs_ksu_allow_current().  Non-NULL exactly
 * while susfs_ksu_allow_kind == 1, which is what lets the inline above test the kind instead of the
 * pointer on every call. */
static bool (*ksu_allow_fn)(uid_t uid);

/* 0 = no source resolved (strict fallback), 1 = KernelSU's predicate.  See the header. */
int susfs_ksu_allow_kind;

/* Whether the control nodes actually carry the ksu_file label, i.e. whether the KernelSU set may
 * be let through the gate at all.  Written once by susfs_relabel_control_nodes(), read by every
 * caller; see ksu_allow_gate.h for why an unrelabelled node has to stay root-only. */
bool susfs_control_relabelled;

/* noinline __nocfi: an indirect call through a resolved address.  CFI checks indirect call sites,
 * and LTO would otherwise inline a small static helper back into a caller that is not marked.
 *
 * The switch is the extension point, and it is deliberately a switch on a kind rather than a chain
 * of ifs: adding a second allow source (another root solution, a local rule table) means adding a
 * case here and setting the kind in init - no caller changes, and the strict default stays put for
 * every kind nobody implemented. */
bool __nocfi noinline susfs_ksu_allow_ask(uid_t uid)
{
	switch (READ_ONCE(susfs_ksu_allow_kind)) {
	case 1:
		return ksu_allow_fn(uid);
	default:
		/* Unreachable while the flag above says a source exists; the strict answer is the safe
		 * one if the kind ever changes under a caller. */
		return uid == 0;
	}
}

/* Name symbol_get() succeeded with, for the matching __symbol_put(). */
static const char *ksu_allow_symbol_used;

int susfs_ksu_allow_gate_init(void)
{
	void *addr = NULL;
	int i;

	for (i = 0; i < ARRAY_SIZE(ksu_allow_symbols); i++) {
		addr = __symbol_get(ksu_allow_symbols[i]);
		if (addr) {
			ksu_allow_symbol_used = ksu_allow_symbols[i];
			break;
		}
	}

	if (!addr) {
		WRITE_ONCE(susfs_ksu_allow_kind, 0);
		pr_warn("susfs_guard_lkm: neither %s nor %s is exported - the privileged-view predicate falls back to uid == 0, so a su-granted app and the manager app are NOT covered here.\n",
			ksu_allow_symbols[0], ksu_allow_symbols[1]);
		return 0;
	}

	ksu_allow_fn = (bool (*)(uid_t))addr;
	WRITE_ONCE(susfs_ksu_allow_kind, 1);	/* only now is there something to ask */
	SUSFS_LOGI("ksu_allow_gate: resolved %s at %px (module reference held) - the privileged-view predicate now answers KernelSU\n",
		   ksu_allow_symbol_used, addr);
	return 0;
}

void susfs_ksu_allow_gate_exit(void)
{
	/* Stop answering first, then drop the reference that pinned kernelsu. */
	WRITE_ONCE(susfs_ksu_allow_kind, 0);
	ksu_allow_fn = NULL;
	if (ksu_allow_symbol_used) {
		__symbol_put(ksu_allow_symbol_used);
		ksu_allow_symbol_used = NULL;
	}
}