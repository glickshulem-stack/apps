# Watch Vault — notes

## What it is
Su's own app store ON the watch (Galaxy Watch 8 Classic, Wear OS). Separate from App Vault (Su: "nothing to do with the regular App Vault"): its own list, own icon (gold watch with a download arrow), no Studio step.

## How it works
- Native Java, `android/watchvault/`, package `com.glickshulem.watchvault`, minSdk 30. Black screen, Navy & Gold cards, version label at the top. No green.
- The list = `watch/apps.json` in the repo (id, name, package, about, icon URL). To add a watch app: add it there; its releases must be `<id>-v<ver>` with `<id>.apk` (build-apks.yml does this for every `android/<id>/`).
- Newest version per app = highest tag from `api.github.com/repos/.../git/matching-refs/tags/<id>-v` (one call per app, no sign-in). Checked when the app opens (if 15+ min since last check) or with "Check for updates". Cached in prefs.
- Install / Update: downloads the APK to cache, PackageInstaller session (USER_ACTION_NOT_REQUIRED on 12+, so apps Watch Vault installed itself update without a tap; others get one confirm tap). Result → InstallReceiver.
- Tap a row = open the app. Hold a row = uninstall (system dialog asks to confirm). Watch Vault shows itself only when it has an update.
- Permission "install unknown apps": the Watch Installer (PC) runs `adb shell appops set com.glickshulem.watchvault REQUEST_INSTALL_PACKAGES allow` right after installing Watch Vault. If it's still off, Watch Vault shows a "One time only" screen with Allow (opens the setting) or Try installing anyway.

## Build + install
- Merge to main → build-apks.yml releases `watchvault-v<ver>` / `watchvault.apk`.
- First install: Watch Installer 0.2 (`watch-installer/`, shared with Quillsong Watch) has an "Install Watch Vault" button.

## Status
- 0.1.0 (2026-12-15): first build. Waiting for Su's test.
