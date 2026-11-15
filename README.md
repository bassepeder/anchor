# Anchor

Anchor is an Android app that blocks adult content and endless feeds, in Chrome and in every other app, and hides the apps you don't want on your phone. It runs as device owner, so it can't be uninstalled or switched off in Settings.

Stricter settings apply right away. Looser ones need an unlock. You ask for one in the app, then restart the phone a set number of times, hours apart.

## Build

With the Android SDK installed (`ANDROID_HOME` set), from this folder:

```bash
./gradlew assembleDebug
```

Or open the folder in Android Studio. GitHub Actions builds and lints every push to `main` and every pull request, and publishes the debug APK as the `anchor-debug-apk` artifact of each run.

A debug build is for testing. adb, safe mode and sideloading keep working, the time between restarts counts in minutes instead of hours, and you can remove the app with adb.

A release build is signed with your debug key, so back up `~/.android/debug.keystore`. Updates must be signed with that same key.

## Install

1. Turn on USB debugging: Settings › About phone › Software information › tap Build number 7 times, then Developer options › USB debugging.
2. Settings › Accounts and backup › Manage accounts: remove **every** account. Remove Secure Folder if you have one. Android refuses to set a device owner while accounts exist.
3. Install the app and make it device owner:

```bash
adb install -t app/build/outputs/apk/debug/app-debug.apk
```

```bash
adb shell dpm set-device-owner app.anchor/.AdminReceiver
```

4. Add your accounts back.
5. Open Anchor and go through the setup wizard. Its last screen notices that Anchor is now device owner and offers **Turn on protection**.

You can also open the app first, go through the wizard, and run the adb command while its last screen is open.

For the release build, install `app-release.apk` (without `-t`) and run the same `dpm` command.

Remove a debug build with:

```bash
adb shell dpm remove-active-admin app.anchor/.AdminReceiver
```

A release build can only be removed through an unlock (Home › Turn Anchor off) or a factory reset from recovery mode.

## Test before going strict

On the debug build, check that:

- Blocked sites fail in Chrome and in other apps.
- `chrome://policy` lists the policies, and incognito is gone.
- Google image search is SafeSearch-filtered in the Google app too.
- Samsung Internet is hidden, and a newly installed browser gets hidden.
- Banking apps work with the filter on.
- The adult-site list downloads (Sites tab).
- The unlock flow works.
- With the filter off, AdGuard works and the Private DNS lock holds.

## Editing the built-in lists

Categories live in `app/src/main/assets/categories.txt`. The format is documented at the top of that file.

## Limits

- Factory reset from recovery mode (hardware buttons) can't be blocked. It's the emergency exit if something breaks.
- Shorts and Reels inside the YouTube or Instagram apps can't be blocked. Hide those apps instead.
- With the DNS filter on and in lockdown mode, the phone has no internet if the filter crashes, until it restarts.
- Freeze apps can stop app updates too.
