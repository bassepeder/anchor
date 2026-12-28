# Install

Anchor has to be made device owner over adb. Read [what device owner means](../README.md#what-device-owner-means) first.

To remove a release build that is device owner, turn it off (Home > Turn Anchor off, which takes an unlock after the first hour), then tap Give up device owner. The only other way is a factory reset from recovery mode. A debug build can also be removed with `adb shell dpm remove-active-admin app.anchor/.AdminReceiver`.

Get an APK from the [releases page](https://github.com/bassepeder/anchor/releases), or [build one](build.md).

1. Turn on USB debugging: Settings > About phone > Software information > tap Build number 7 times, then Developer options > USB debugging.
2. Connect the phone, unlock it and accept the **Allow USB debugging?** prompt. `adb devices` should list the phone as `device`, not `unauthorized`.
3. Settings > Accounts and backup > Manage accounts: remove **every** account. Remove Secure Folder if you have one. Android refuses to set a device owner while accounts exist.
4. Install the app. For a release APK:

```bash
adb install app-release.apk
```

For a debug build, which needs `-t`:

```bash
adb install -t app/build/outputs/apk/debug/app-debug.apk
```

5. Make it device owner:

```bash
adb shell dpm set-device-owner app.anchor/.AdminReceiver
```

6. Check that it worked. This should print `app.anchor/.AdminReceiver,DeviceOwner`:

```bash
adb shell dpm list-owners
```

7. Add your accounts back, open Anchor and go through the setup wizard. Its last screen offers **Turn on protection**. For the first hour after that you can still turn Anchor off from Home without an unlock, so check that your apps still work.

## Common issues

### `adb: device unauthorized`

The phone hasn't accepted this computer for USB debugging. Unlock the phone and accept the prompt. If no prompt appears, unplug and replug the cable, or use Developer options > Revoke USB debugging authorisations and connect again.

### `Not allowed to set the device owner because there are already some accounts on the device`

An account is still registered. Apps such as WhatsApp and Garmin Connect register their own accounts, and so does a Samsung account, so look beyond Google. List what is left:

```bash
adb shell dumpsys account | grep -A 5 "Accounts:"
```

The accounts are listed right under the `Accounts:` count. Remove each one in Settings > Accounts and backup > Manage accounts, or sign out in the app that owns it, until it reads `Accounts: 0`.

### `Not allowed to set the device owner because there are already several users on the device`

The phone has more than one user. Secure Folder, a work profile and Samsung's Dual Messenger each count as one. List them:

```bash
adb shell pm list users
```

Only user 0 may remain. Remove Secure Folder in Settings > Security and privacy > More security settings > Secure Folder, remove any work profile, and turn off Dual Messenger in Settings > Advanced features.

### `Trying to set the device owner, but device owner is already set`

Another app already holds the role. `adb shell dpm list-owners` shows which one. If it is Anchor, there is nothing left to do. Otherwise that app has to give the role up, or the phone has to be factory reset, before Anchor can take it.

### `Unknown admin: ComponentInfo{app.anchor/app.anchor.AdminReceiver}`

Anchor isn't installed, or the component name was mistyped. Check with `adb shell pm list packages app.anchor`, install the app if it is missing, and run the command with exactly `app.anchor/.AdminReceiver`.

### `INSTALL_FAILED_TEST_ONLY`

A debug build was installed without `-t`. Add the flag.

### `INSTALL_FAILED_UPDATE_INCOMPATIBLE`

The installed build is signed with a different key, which happens when switching between a debug and a release build. Uninstall the old one first with `adb uninstall app.anchor`. If the old build is device owner, remove that role first.
