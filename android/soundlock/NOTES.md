# Sound Lock: notes

## What it is
Su's own sound player for the Galaxy Watch 8 Classic, behind a brass combination lock. Its own app, installed from Watch Vault. 0.1 is only the lock, to try on the watch. Later: sound list (engraved brass bars), playing screen, and a small tablet app that sends sound to the watch.

## The lock (design final, Su 2026-12-22)
- Dial with 24 numbers (0-23), one bezel click each (24 is a guess until Su counts the real clicks). The code is always 3 numbers: right to the 1st, left to the 2nd, right to the 3rd.
- Three number wheels: all roll to the 1st; turning back stops wheel 1; turning again stops wheel 2. In the last part turning back only corrects the 3rd number.
- Resting 1.1 s on the 3rd number tries the code. Wrong = buzz, shake, back to 0. Right = fly in through the gears. A tap on the lock starts over.
- Light and shadows follow only the tilt of the watch (gravity sensor, only while the lock shows). No shadow inside the engraved numbers.
- Leaving the app always locks it. Only a salted hash of the code is saved. Forgotten code: uninstall and install again.

## How it works
- Native Java, `android/soundlock/`, minSdk 30, OpenGL ES 3, no libraries.
- `Combo.java` = the lock's rules (no Android in it). `LockView.java` = drawing; clicks are targets for a critically damped spring (W = 15); draws only while something moves. `MainActivity.java` = steps, bezel, buzz, saving.
- `assets/`: `*.frag` + `quad.vert` shaders; `dn/pn/wn.bin` = shape of dial, bridge and wheels (half floats: slope x, slope y, height, alpha); `db/pb/wb.png` = their colour, alpha = shine; `G*.png` gears.
- The open screen counts bezel clicks and shows the measured pictures per second.

## Build
Merge to main: build-apks.yml releases `soundlock-v<ver>`. Watch Vault finds it through `watch/apps.json`.

## Status
- 0.1.0 (2026-12-22): first test of the lock.
