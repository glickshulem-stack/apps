# Watch Browser — notes

## What it is
A tiny web browser for Su's Galaxy Watch 8 Classic (Wear OS). Shows in Watch Vault as "Browser". Navy & Gold, no green, version label at the top of the start screen.

## How it works
- Native Java, `android/watchbrowser/`, package `com.glickshulem.watchbrowser`, minSdk 30, one file `MainActivity.java` (views made in code).
- Start screen (Su picked "Simple list" + "Both"): search bar (watch keyboard or voice; text with a dot = address, else Google search) and a list of saved sites (prefs "sites" JSON; first run: Google, Weather, News, Wikipedia). Tap = open, hold = Remove.
- Page: GeckoView (Wear OS has no WebView) fills the screen; one small gold ☰ at the bottom (Su picked) opens Back / Home / Save site / Reload. Back swipe = page back, then start screen. Bezel scrolls page and list.
- Releases: build-apks.yml makes `watchbrowser-v<ver>` / `watchbrowser.apk`; listed in `watch/apps.json` for Watch Vault.

## Status
- 0.2.2: searches from the bar use html.duckduckgo.com (Google results were white); GeckoView TextureView backend; small 'Loading x%' / 'Couldn't load' line on top.
- 0.2.1: native libs compressed (useLegacyPackaging) to shrink the 290 MB APK.
- 0.2.0: Firefox's GeckoView engine inside (Su chose; app ~60-80 MB, arm64 + armeabi-v7a). GeckoView pinned to 128.x (newer needs compileSdk 37). Page paused when app hidden.
- 0.1.1: no crash on open; web engine made only when a site opens, with a message if the watch has none (Wear OS has no WebView, likely the 0.1.0 crash).
- 0.1.0 (2026-12-17): first build (picture /mnt/project-files/watch-browser/confirm-0.1.png). Waiting for Su's test.

## To-do / ideas
- None yet.
