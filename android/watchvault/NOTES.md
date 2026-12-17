# Watch Vault — notes

## What it is
Su's own app store ON the watch (Galaxy Watch 8 Classic, Wear OS). Separate from App Vault (Su: "nothing to do with the regular App Vault"): its own list, own icon (gold watch with a download arrow), no Studio step.

## How it works
- Native Java, `android/watchvault/`, package `com.glickshulem.watchvault`, minSdk 30. Black screen, Navy & Gold cards, version label at the top. No green.
- The list = `watch/apps.json` in the repo (id, name, package, about, icon URL). To add a watch app: add it there; its releases must be `<id>-v<ver>` with `<id>.apk` (build-apks.yml does this for every `android/<id>/`).
- Newest version per app = highest tag from `api.github.com/repos/.../git/matching-refs/tags/<id>-v` (one call per app, no sign-in). Checked when the app opens (if 15+ min since last check) or with "Check for updates". Cached in prefs.
- Install / Update: downloads the APK to cache, PackageInstaller session (USER_ACTION_NOT_REQUIRED on 12+, so apps Watch Vault installed itself update without a tap; others get one confirm tap). Result → InstallReceiver.
- Look (0.2, Su picked "Spotlight + ring"): one big app per page on a navy radial glow; real icon in a glowing gold ring, NEW badge, serif name, "old → new" version, big gold Install/Update (outlined Open when up to date). Gold ring around the screen: thin rim when idle, fills 0-100% while downloading, spins while installing. Bezel or swipe glides to the next app; neighbours peek at the sides; last page = Check for updates. Tap icon = open, hold icon = uninstall. Watch Vault shows itself only when it has an update.
- Permission "install unknown apps": the Watch Installer (PC) runs `adb shell appops set com.glickshulem.watchvault REQUEST_INSTALL_PACKAGES allow` right after installing Watch Vault. If it's still off, Watch Vault shows a "One time only" screen with Allow (opens the setting) or Try installing anyway.

## Build + install
- Merge to main → build-apks.yml releases `watchvault-v<ver>` / `watchvault.apk`.
- First install: Watch Installer 0.2 (`watch-installer/`, shared with Quillsong Watch) has an "Install Watch Vault" button.

## Status
- 0.3.1 (2026-12-17): apps over 25 MB (HEAD size; unknown = also) request Wi-Fi via ConnectivityManager.requestNetwork(TRANSPORT_WIFI) and download over that Network until done, then release. Cancel button (in app, on the button, and in the notification). Line says "Wi-Fi on · 30% · …" (no symbol, Su).
- 0.3.0 (2026-12-17): downloads run in DownloadService (foreground dataSync + notification with gold bar, wake lock), keep going when the app is closed, resume with HTTP Range, retry when the internet drops; kept in files/apks/<id>-<ver>.apk; done: installs if open, else "ready, tap to install" notification. For Browser (~290 MB). Picture background-download.png.
- 0.2.3 (2026-12-16): swipe follows the finger live (one copy of each icon in a carousel, `pos` float); on release it glides to the nearer app; bezel clicks add up. Picture swipe-finger.png.
- 0.2.2 (2026-12-16): swipe = shrink and grow (Su, picture swipe-steps.png): big icon shrinks to a small side icon, next one grows into the middle, text crossfades; side icons are whole small circles (no cut-off pages).
- 0.2.1 (2026-12-16): smoother pages (Su: "transition is very bad"). One bezel click = one app; old page slides out while the new slides in (260 ms ease-out, no fade), clicks during a glide carry on smoothly; haptic tick; swipe drags the page with the finger.
- 0.2.0 (2026-12-15): full redesign, everything much bigger (Su said 0.1 looked too small). Pictures: /mnt/project-files/watch-vault/combo-confirm.png.
- 0.1.0 (2026-12-15): first build (small list).
