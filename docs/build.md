# Build

With the Android SDK installed and `ANDROID_HOME` set:

```bash
./gradlew assembleDebug
```

A debug build is for testing. adb, safe mode and sideloading keep working, restarts only need to be minutes apart, and adb can remove the app. A release build is the one to actually use.

GitHub Actions builds and lints every push to `main` and every pull request, and attaches both APKs to the run. Pushing a tag like `v0.1.0` publishes a signed GitHub release.

Next: [install it on a phone](install.md).
