# Install

Anchor has to be made device owner over adb. Read [what device owner means](../README.md#what-device-owner-means) first.

Get an APK from the [releases page](https://github.com/bassepeder/anchor/releases), or [build one](build.md).

1. Turn on USB debugging: Settings > About phone > Software information > tap Build number 7 times, then Developer options > USB debugging.
2. Settings > Accounts and backup > Manage accounts: remove **every** account. Remove Secure Folder if you have one. Android refuses to set a device owner while accounts exist.
3. Install the app and make it device owner:

```bash
adb install -t app/build/outputs/apk/debug/app-debug.apk
```

```bash
adb shell dpm set-device-owner app.anchor/.AdminReceiver
```

4. Add your accounts back, open Anchor and go through the setup wizard. Its last screen offers **Turn on protection**.

For a release build, install `app-release.apk` without `-t`. A debug build can be removed with `adb shell dpm remove-active-admin app.anchor/.AdminReceiver`. A release build can only be removed through an unlock (Home > Turn Anchor off) or a factory reset from recovery mode.
