# Anchor

Anchor is an Android app that blocks adult content and endless feeds, in Chrome and in every other app, and hides the apps you don't want on your phone. It runs as device owner, so it can't be uninstalled or switched off in Settings.

Stricter settings apply right away. Looser ones need an unlock. You ask for one in the app, then restart the phone a set number of times, hours apart.

## Build

With the Android SDK installed and `ANDROID_HOME` set:

```bash
./gradlew assembleDebug
```

A debug build is for testing. adb, safe mode and sideloading keep working, restarts only need to be minutes apart, and adb can remove the app. A release build is the one to actually use.

GitHub Actions builds and lints every push to `main` and every pull request, and attaches both APKs to the run. Pushing a tag like `v0.1.0` publishes a signed GitHub release.

## Install

1. Turn on USB debugging: Settings › About phone › Software information › tap Build number 7 times, then Developer options › USB debugging.
2. Settings › Accounts and backup › Manage accounts: remove **every** account. Remove Secure Folder if you have one. Android refuses to set a device owner while accounts exist.
3. Install the app and make it device owner:

```bash
adb install -t app/build/outputs/apk/debug/app-debug.apk
```

```bash
adb shell dpm set-device-owner app.anchor/.protection.AdminReceiver
```

4. Add your accounts back, open Anchor and go through the setup wizard. Its last screen offers **Turn on protection**.

For a release build, install `app-release.apk` without `-t`. A debug build can be removed with `adb shell dpm remove-active-admin app.anchor/.protection.AdminReceiver`. A release build can only be removed through an unlock (Home › Turn Anchor off) or a factory reset from recovery mode.

## Test before going strict

On the debug build, check that:

- Blocked sites fail in Chrome and in other apps, and `chrome://policy` lists the policies.
- Google image search is SafeSearch-filtered in the Google app too.
- Samsung Internet is hidden, and a newly installed browser gets hidden.
- Banking apps work with the filter on.
- The adult-site list downloads (Sites tab), and the unlock flow works.
- With the filter off, AdGuard works and the Private DNS lock holds.

## Built-in lists

Categories live in [`categories.txt`](app/src/main/assets/categories.txt). The format is documented at the top of the file.

## Limits

- Factory reset from recovery mode can't be blocked. It's the emergency exit if something breaks.
- Shorts and Reels inside the YouTube and Instagram apps can't be blocked. Hide those apps instead.
- With the DNS filter on, the phone has no internet while the filter isn't running.
- Freeze apps can stop app updates too.
