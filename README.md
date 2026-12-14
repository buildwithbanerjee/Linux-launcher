# PocketLinux

PocketLinux is a standalone, rootless Linux workspace for Android. The first target is the 32-bit ARMv7 Redmi 9A running Android 10.

## Current implementation

- Native Android app with a desktop / utility-bar / touchpad layout.
- ARMv7 PRoot runtime installer, pinned to a specific upstream archive and verified using its Git blob SHA-1.
- Alpine Linux 3.25.0 ARMHF minirootfs installer, verified against the official SHA-256 checksum before extraction.
- Rootless shell command runner.
- Linux package import for `.deb` and `.AppImage` files into PocketLinux private storage.
- Optional Android 10 shared-storage bind mount at `/mnt/shared`.
- GitHub Actions builds the APK and deploys the website with the APK as a direct file download.

## Download

**Website:** https://buildwithbanerjee.github.io/Linux-launcher/

**Direct APK:** https://buildwithbanerjee.github.io/Linux-launcher/downloads/PocketLinux-latest.apk

The direct link serves the APK itself. You do not need to download or extract a workflow-artifact ZIP.

## Build

Requirements: JDK 17, Android SDK platform 35, Android build-tools 35.0.0, and Gradle 8.9.

```bash
gradle --no-daemon assembleDebug
```

The APK is built as a normal Android application. The initial Linux runtime targets `armeabi-v7a` / ARMHF.

## First-run Linux setup

1. Install PocketLinux on the ARMv7 Android device.
2. Open PocketLinux and tap **Install Linux Environment**.
3. The app downloads and verifies the PRoot runtime and Alpine ARMHF base system.
4. After installation, use the terminal input to run commands such as `uname -a`, `apk update`, and `apk add <package>`.
5. On Android 10, tap **STOR** and grant storage permission to expose shared storage inside Linux at `/mnt/shared`.

The first base system is Alpine because its ARMHF minirootfs is compact and suits a 2 GB phone. A Debian/glibc profile can be added later where application compatibility requires it.

## Current limitations

- This is an early terminal/runtime milestone, not yet the full graphical Linux desktop.
- The embedded X11/VNC display, window manager, mouse-pointer bridge, and persistent interactive shell are still in development.
- Imported `.deb` and `.AppImage` files are copied into PocketLinux storage; package installation and GUI launching are not implemented yet.
- Linux binaries must match ARMHF. x86 and x86_64 AppImages cannot run natively on the Redmi 9A.
- AppImage compatibility also depends on its runtime requirements; AppImage does not mean every Linux binary is universally compatible.

## Third-party components

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [LICENSES/PROOT-COPYING](LICENSES/PROOT-COPYING).

