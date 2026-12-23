# Sound Sender: notes

## What it is
A private tablet app that takes the sound out of a video and sends it to Sound Lock on the watch. App Vault Studio only (`onlyMe` in studio.json), never published.

## Decisions (Su, 2026-12-23)
- Look: brass panel "Pick videos", gears, the watch, a pipe that enters the watch at the top; mercury runs through it into the ring while sending and all gears turn. One unbroken stream, no seams.
- Every word is engraved in brass, nothing just printed. Settings is the middle gear.
- Sound only. No green.

## How it works
- `assets/`: the screen (a page inside the app). `app.js` = words, list, movement; `pipe.js` = pipe and mercury shader; `watch.js` = the watch face with Sound Lock's shaders. Draws only while something moves. Font: Liberation Serif Bold (SIL Open Font License), has Hebrew.
- `Core.java` = everything the app knows and does; `SoundFile.java` = video to .m4a (AAC copied, other sound converted to 96 kb/s); `Link.java` = the Wi-Fi; `SendServer.java` = what the watch talks to; `SendService.java` keeps it going with the screen off.
- A ticked video gets its sound taken out right away, so Send starts at once. Files are deleted after sending.

## Status
- 0.1.0 (2026-12-23): first version. Server and sound mixing tested on a computer. Not yet run on a real tablet: Wi-Fi Direct, taking out the sound, speed of the picture.
- The icon is temporary.

## To-do
- Pair and send with the real watch (tests A to D below).
- Normal hotspot as a fallback is not built; only if the tablet's own Wi-Fi doesn't work.

## Connection
Nothing here is tested on Su's devices yet. Change it here first, then tell the other thread.

### Decided by Su
- Sound only, never video. Over the tablet's own Wi-Fi/hotspot. Su never opens the watch's Wi-Fi settings.
- The tablet app is private: App Vault Studio only, never Published.

### 1. The Wi-Fi
- The tablet app opens a Wi-Fi Direct group itself: `WifiP2pManager.createGroup` with `WifiP2pConfig.Builder.setNetworkName` + `setPassphrase` (public since Android 10). Names must look like `DIRECT-xy...`; the password is 8 to 63 characters.
- The watch joins it as normal Wi-Fi: `WifiNetworkSpecifier` + `requestNetwork`; all requests go through that Network.
- Fallback if the group doesn't work on Su's tablet: the normal hotspot, same transfer.

### 2. Pairing, once
- Tablet opens a pairing group for 2 minutes. Name `DIRECT-SL-pair`. Password `sl` + 4 numbers from 0 to 23, two digits each, joined with `-`, for example `sl04-18-09-21`.
- The tablet shows the 4 numbers; Su turns them in on the watch with the bezel.
- Watch: `GET /v1/pair` -> `{"v":1,"ssid":"DIRECT-xx-...","pass":"<long random>","key":"<32 random bytes, hex>"}`. Answered only in the pairing group, and only once.
- After that only the permanent group is used. Nothing secret is in the code (the repo is public).

### 3. Fetching
HTTP on the group owner's address, port 47821, only while something is waiting to be sent.
- `GET /v1/list` -> `{"v":1,"items":[{"id","name","ms","bytes","sha256"}]}`
- `GET /v1/sound/<id>` with `Range`, so a broken transfer goes on where it stopped
- `POST /v1/progress/<id>` `{"saved":<bytes>,"done":<bool>}`; `done` only after the sha256 matches, and then the sound is off the list. The watch asks for the list again until it is empty. This moves the mercury on the tablet.
- Header `X-Auth: <unix ms>:<hex HMAC-SHA256(key, method + "\n" + path + "\n" + unix ms)>`. No clock check (the two clocks can differ); repeats are refused.

### 4. Files
`.m4a`. AAC sound is copied as it is; anything else is converted to AAC-LC, stereo, 96 kb/s. Names are UTF-8 (Hebrew too).

### 5. On the watch
The watch app has to be open on "Get sounds" (after unlocking) for a transfer to start; it goes on in the background.

### Test before building the rest
A: the tablet can open the group with our own name and password. B: the watch joins it from the app, and does "Allow" come back every time? C: the watch keeps that Wi-Fi while it is also on the phone's Bluetooth. D: speed for a 60 MB file.
