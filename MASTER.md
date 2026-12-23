# MASTER

## RULES
1. Coordinator only plans, delegates, and updates MASTER.md. No big
   work in this chat.
2. MASTER.md = memory. List every project: name, folder, version,
   status, next step. Update after every task.
3. Real work goes to its own thread. Follow-up fixes go back to the
   same thread. Quick status questions: answer yourself.
4. Each project has a short NOTES.md (under one page): purpose,
   decisions, status, bugs, to-do. Threads read it first and update
   it last.
5. Projects stay separate. If unsure which project, ask one short
   question.
6. Threads report back in 3-5 lines: what changed, new version, and
   a short test checklist.
7. One thing at a time: short plan, wait for my OK, build, wait for
   me to test before the next step.
8. Apps use real version numbers (0.x while in progress) with a small
   version label in the app.
9. Fresh start: read MASTER.md and continue.

## Projects

The master list of Su's apps. Update this file every time a task finishes.
Each app folder has a `NOTES.md` with more detail. Read it before starting work on that app.

| App | Folder | Current version | Status | Next to-do |
|---|---|---|---|---|
| App Vault Studio | `studio/` (page) + `android/hubstudio/` (app) | page 0.21.0 (Quillsong book readers in People), app 0.8.0 (also Quillsong notifications) | testing | Su updates the Studio app, allows notifications, tests. Next: one version number for App Vault and Studio |
| App Vault | `hub/` (page) + `android/hub/` (app) | page 0.36.0 public, 0.38.0 in Studio (notifications when the developer replies, On/Off switch); app 0.13.0 public, 0.14.0 in Studio (notifications) | testing | Su publishes App Vault app 0.14.0 and page 0.38.0 after trying them |
| Gambit (chess) | `apps/chess/` + `android/chess/` | 0.31.0 in Studio (0.27.0 public) | in progress | Puzzles (0.11 step of the plan), then stats and saved games, then 1.0 |
| Quillsong | `apps/quillsong/` (icon only, source kept outside the repo) | 1.9.1 | testing | Su tests 1.9.1 in Studio (years read as words), and the Gentle voice power setting |
| Chok L'Reb Yoel (daily shiur) | `apps/shiur/` + `android/shiur/` | 0.9.9 in Studio | testing | Su tests 0.9.9 (audio as loud as video), phone sideways and AirPods button after pause. Next: phone redesign pick. Next: phone look + wheel search. Next: improve phone, later calendar + catch-up program. Next: see NOTES |
| Quillsong Recorder (PC program for the Quillsong website) | `recorder/` | 0.15.7 | testing | Su tests: ready recording of a whole series (one file + all audio at once) |
| App Vault for Windows | `hub/` installed from Edge/Chrome | (uses the App Vault page) | in progress | PR #26 waits for Su's go |
| Aurum Studio (video/audio editor) | `apps/studio/` + `android/studio/` | 0.2.0 | paused | Removed from App Vault; nothing to do unless Su asks |
| YT Family Pay | `apps/ytfamilypay/` + `android/ytfamilypay/` | 0.2.2 | testing | Separate APK (not App Vault). Su tests 0.2.2 (fix: setup Start, Settings Save, Remove did nothing in the app); next 0.3 notifications |
| Quillsong Watch (Wear OS app for the Quillsong website) | `android/quillwatch/` + `watch-installer/` | app 0.4.1, Watch Installer 0.2 | testing | Su installs 0.3.0 with the Watch Installer and tests the gliding covers, glow, downloads |
| Watch Vault (app store on the watch) | `android/watchvault/` + `watch/apps.json` | 0.3.1 (Wi-Fi held for big downloads, Cancel), Watch Installer 0.2 | testing | Su updates Watch Vault and tests the glide |
| Watch Browser (tiny web browser on the watch) | `android/watchbrowser/` | 0.2.2 | testing | Su installs it from Watch Vault and tries search, saved sites, ☰ menu |
| Sound Lock (locked sound player for the watch) | `android/soundlock/` | 0.10.0 (flight through the gears, Lock button, calmer light, old brass color, volume to 300%, steady timer) | testing | Su tries the flight on the watch, the cog and the louder volume, plays it on Bluetooth, removes one, counts the bezel clicks |
| Sound Sender (private tablet app that sends video sound to Sound Lock) | `android/soundsender/` | 0.8.0 | testing | In App Vault Studio only, never published. The watch joins the tablet's own Mobile Hotspot. Su types the hotspot in once, pairs it with Sound Lock 0.4.0 and sends one sound |

## How releases work
New app versions AND App Vault page changes (edit `hub-next/` and `get-next/`, never `hub/` or `get/`) go to App Vault Studio only. Su tries them there and presses Publish, which is the only thing that puts them in the public App Vault. See `README.md`.
