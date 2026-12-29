#![no_main]

mod init;

use rustix::{cstr, runtime::execve};
/// # Safety
/// This is the entry point of the program
/// We cannot use the main because rust will abort if we don't have std{in/out/err}
/// https://github.com/rust-lang/rust/blob/3071aefdb2821439e2e6f592f41a4d28e40c1e79/library/std/src/sys/unix/mod.rs#L80
/// So we use the C main function and call rust code from there
#[unsafe(no_mangle)]
pub unsafe extern "C" fn main(argc: i32, argv: *const *const u8, envp: *const *const u8) -> i32 {
    // The real init must never receive an empty argv.
    let fallback_argv: [*const u8; 2] = [cstr!("init").as_ptr().cast(), std::ptr::null()];
    let argv = if argc <= 0 || argv.is_null() || unsafe { (*argv).is_null() } {
        fallback_argv.as_ptr()
    } else {
        argv
    };
    let fallback_envp: [*const u8; 1] = [std::ptr::null()];
    let envp = if envp.is_null() {
        fallback_envp.as_ptr()
    } else {
        envp
    };

    // Exec the real init directly, never /init: if replacing /init failed,
    // /init is still ksuinit and exec'ing it would loop forever.
    let mut candidates: Vec<&std::ffi::CStr> = Vec::new();
    match init::init() {
        Ok(real_init) => candidates.push(match real_init {
            "/init.real" => cstr!("/init.real"),
            _ => cstr!("/system/bin/init"),
        }),
        Err(e) => log::error!("ksuinit init failed: {e:?}"),
    }
    for fallback in [cstr!("/init.real"), cstr!("/system/bin/init")] {
        if !candidates.contains(&fallback) {
            candidates.push(fallback);
        }
    }
    for candidate in candidates {
        log::info!("exec {candidate:?}");
        unsafe {
            execve(candidate, argv, envp);
        }
        log::error!("exec {candidate:?} failed");
    }

    // PID 1 must never exit (kernel panic) and must not busy-loop either:
    // park here so the failure stays visible in kmsg instead.
    log::error!("cannot exec real init, parking PID 1");
    loop {
        std::thread::sleep(std::time::Duration::from_secs(3600));
    }
}
