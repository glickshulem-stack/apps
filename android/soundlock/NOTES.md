# Sound Lock: notes

## What it is
Su's own sound player for the Galaxy Watch 8 Classic, behind a brass combination lock. Its own app, installed from Watch Vault. Next: receiving sound from the private tablet app (its own thread).

## The lock (design final, Su 2026-12-22)
- Dial with 24 numbers (0-23), one bezel click each (24 is a guess until Su counts the real clicks). The code is always 3 numbers: right to the 1st, left to the 2nd, right to the 3rd.
- Three number wheels: all roll to the 1st; turning back stops wheel 1; turning again stops wheel 2. In the last part turning back only corrects the 3rd number.
- Resting 1.1 s on the 3rd number tries the code. Wrong = buzz, shake, back to 0. Right = fly in through the gears. A tap on the lock starts over.
- Light and shadows follow only the tilt of the watch (gravity sensor, only while the lock shows). No shadow inside the engraved numbers.
- Leaving the app always locks it. Only a salted hash of the code is saved. Forgotten code: uninstall and install again.

## Sounds and playing (looks picked by Su, 2026-12-22)
- List: the chosen name is engraved in a brass bar; bezel click or swipe = next name, tap the bar = play. Last row = Settings (bezel click counter, new code, version). Two samples show until real sounds are in `files/sounds`.
- Playing: time left on number wheels that spring from one number to the next (seconds, then minutes, then hours), everything engraved with real shadows, gears turn while it plays, progress ring = silver mercury in one unbroken stream (no seams). Steel disc behind the gears stays still. Bezel = volume, 15 s skips, swipe right = back to the list.
- Sound goes on with the screen off and behind the lock; the notification never shows the name. The place in each sound is kept.

## How it works
- Native Java, `android/soundlock/`, minSdk 30, OpenGL ES 3, no libraries.
- `Combo.java` = the lock's rules (no Android in it). `StageView` + `Gfx` = drawing (only while something moves); scenes: `LockScene` (critically damped spring, W = 15), `ListScene`, `PlayScene` (W = 24, small bounce). `Words` = names drawn on the watch, then engraved by the shader. `Player` + `PlayService` = sound. `MainActivity` = steps, bezel, touch, saving.
- `assets/`: `*.frag` + `quad.vert` shaders; `dn/pn/wn.bin` = shape of dial, bridge and wheels (half floats: slope x, slope y, height, alpha); `kn/vn/ln` the same for playing plates, minute wheels, list bar; `ks/ls` soft shadows; `db/pb/wb.png` = their colour, alpha = shine; `G*.png` gears.
- Settings shows the measured pictures per second of the lock.

## Build
Merge to main: build-apks.yml releases `soundlock-v<ver>`. Watch Vault finds it through `watch/apps.json`.

## Status
- 0.2.0 (2026-12-22): sound list, playing screen, two sample sounds.
- 0.1.0 (2026-12-22): first test of the lock.
