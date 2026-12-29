# Prime Patch

<p align="center"><img src="assets/prime-patch-logo.png" width="160" alt="Prime Patch logo"></p>

**Prime Patch** — Android root management app by **Prime Monir** (প্রাইম মনির).
Patch, flash, and manage kernel-level root from one clean manager.

> কথার চেয়ে কাজেই আমার পরিচয় — কাজই পরিচয়।

**Version:** 1.0.0 · **Package:** `com.primemonir.primepatch` · **Min Android:** 8.0 (API 26)

---

## পরিচিতি / About

Prime Patch একটি kernel-based root manager। Boot/init_boot image patch করে
flash করার মাধ্যমে root চালু হয়, তারপর এই app দিয়েই superuser permission,
module আর root status manage করা যায়।

Prime Patch is built on the proven KernelSU architecture: a kernel-side
component (LKM), a Rust userspace daemon (`ksud`), and this manager app.
The manager is cryptographically tied to the kernel — the kernel only
trusts a manager APK signed with the matching certificate, so no random
app can claim root control.

## Features

- **Boot image patching** — patch করা file `PrimePatch_patched_*.img` নামে save হয়
- **Superuser management** — কোন app root পাবে, per-app নিয়ন্ত্রণ
- **Module system** — KernelSU-compatible module install/manage
- **LKM support** — সব প্রধান GKI KMI-র জন্য `kernelsu.ko` build (android12-5.10 → android17-6.18)
- **Signature-verified manager** — kernel শুধু সঠিক signature-এর manager-কেই মানে
- **Premium Compose UI** — Prime Patch branding, smooth animation, dark-friendly design

## Install / Patch নির্দেশ

1. Release থেকে `PrimePatchV100.apk` download করে install করো।
   পুরনো Prime Patch থাকলে আগে **uninstall** করো (signature বদলেছে)।
2. App খুলে **Install** flow-তে যাও — নিজের ফোনের exact build-এর
   stock `boot.img` / `init_boot.img` select করো।
3. Patch করা image (`PrimePatch_patched_*.img`) fastboot দিয়ে flash করো:
   `fastboot flash init_boot PrimePatch_patched_*.img` (partition ফোনভেদে আলাদা হতে পারে)
4. Reboot-এর পর Prime Patch খুললেই root status দেখা যাবে।

⚠️ **সতর্কতা:** প্রথম test spare/নিজের ফোনে করো, customer-এর ফোনে সরাসরি নয়।
ভুল image flash করলে bootloop হতে পারে — stock firmware আর recovery path
আগে থেকে তৈরি রাখো। Bootloader unlock ছাড়া flash হবে না, unlock-এ data wipe হয়।

## Developer — Prime Monir

- Website: https://prime-web.netlify.app/
- YouTube: https://youtube.com/@pm-tech01
- Telegram: https://t.me/Primemonir
- GitHub: https://github.com/primemonir

> কথার চেয়ে কাজেই আমার পরিচয়

## Build from source

Manager build (JDK 21, Android SDK 36):

```bash
cd manager
bash ./gradlew :app:assembleRelease
```

Full build (Rust `ksud` সহ, Linux x86-64 + NDK + `cross` লাগবে):

```bash
bash ./build.sh
```

LKM build GitHub Actions workflow দিয়ে হয় — `kernel/Kbuild`-এ manager
certificate-এর size/hash (`KSU_NEXT_MANAGER_SIZE` / `KSU_NEXT_MANAGER_HASH`)
বসানো থাকে, যাতে তৈরি kernel শুধু Prime Patch manager-কেই trust করে।
নিজের fork বানালে নিজের keystore-এর hash বসাতে হবে।

## Credits / কৃতিত্ব

**Based on [KernelSU Next](https://github.com/KernelSU-Next/KernelSU-Next)**,
which is itself derived from [KernelSU](https://github.com/tiann/KernelSU).
Prime Patch-এর branding, UI আর manager identity Prime Monir-এর নিজের কাজ;
kernel/userspace architecture upstream project-গুলোর অবদান। তাদের কাজের
জন্য আন্তরিক ধন্যবাদ।

## License

Prime Patch is free software, licensed under the **GNU General Public
License v3.0 (GPL-3.0)** — see the [LICENSE](LICENSE) file for the full text.

এর মানে: তুমি এই source ব্যবহার, পড়া, বদলানো আর বিতরণ করতে পারো,
তবে বিতরণ করলে source-ও একই GPL-3.0 license-এ খোলা রাখতে হবে এবং
মূল credit অক্ষুণ্ণ রাখতে হবে। কোনো warranty নেই — নিজের দায়িত্বে ব্যবহার করো।

---

**Developer:** Prime Monir · **Brand:** PRIME MONIR / প্রাইম মনির
