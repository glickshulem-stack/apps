# Sound Sender: notes

## What it is
A private tablet app that takes the sound out of a video and sends it to Sound Lock on the watch. App Vault Studio only (`onlyMe` in studio.json), never published.

## Decisions (Su, 2026-12-23)
- Look: the watch in the middle, gears, a plate "Pick videos", a pipe that enters the watch at the top; mercury runs through it into the ring while sending and all gears turn. One unbroken stream, no seams.
- Every word is engraved in brass, nothing just printed. Settings is the middle gear.
- Sound only. No green.

## How it works
- `assets/`: the screen (a page inside the app). `app.js` = words, list, movement; `pipe.js` = pipe and mercury shader; `watch.js` = the watch face with Sound Lock's shaders. Draws only while something moves. Font: Liberation Serif Bold (SIL Open Font License), has Hebrew.
- `Core.java` = everything the app knows and does; `SoundFile.java` = video to .m4a (AAC copied, other sound converted to 96 kb/s); `Pairing.java` = Bluetooth, `Handshake.java` = its codes; `SendServer.java` = what the watch talks to; `SendService.java` keeps it going with the screen off.
- A ticked video gets its sound taken out right away, so Send starts at once. Files are deleted after sending.

## Status
- 0.8.0 (2026-12-23): while sound is taken out, mercury flows in as one steady stream and fills the ring with the percentage (Su saw drops and doesn't want them), and the time runs down to zero (Su: how much is still left, not how much is done). It counts the sound left in all videos. The ring stays full until Send sound. With 0.7.0 on Su's tablet 7 of 8 videos were ready.
- 0.7.0 (2026-12-23), after a real test where 4 of 7 videos were left out and sending sat at 0 MB: sound Android can't read goes through ExoPlayer's reader and FFmpeg (`WideFeed.java`, `FfmpegSound.java`); tapping the plate shows what was left out and why; AAC above 160 kb/s or with more than 2 channels is made smaller (96 kb/s) so it goes over faster; any shared Wi-Fi works, not only the hotspot (`Address.java`); a dropped sound no longer blocks the server (before, 4 of them left nobody to answer; shown and fixed in a test on a computer); a stuck sending says how much went out and how much arrived. Why the first try stalled is not known. FFmpeg and the new reader are not tested on a device.
- The FFmpeg library is GPL-3.0 (org.jellyfin.media3:media3-ffmpeg-decoder); this app's source is public in this repo.
- 0.6.0 (2026-12-23): gears turn and the watch's time runs while sound is taken out, with the time left; converting keeps the decoder and encoder busy at the same time, three videos at once. The loop was tested with pretend codecs on a computer; the real speed is not measured. Seen on Su's tablet with 0.4 or 0.5: seven videos, the percentage goes up.
- 0.5.0 (2026-12-23): "My files" on the picking screen opens the tablet's own file picker, for videos in any folder.
- 0.4.0 (2026-12-23): no list on the main screen (Su picked "No list at all"); a picking screen where many videos are ticked at once; Send sound only works when every sound is finished, with a percentage until then. While the server is open the tablet advertises the hint below, so the watch keeps its Wi-Fi off until then (`Ready.java`). Not tested on a device.
- 0.3.0 (2026-12-23), after the first real test, where pairing never finished: numbers 1 to 23 (a 0 left nothing to turn on the watch), 10 minutes instead of 2, the screen stays on, and the tablet says how far pairing is.
- 0.2.0 (2026-12-23): the tablet's normal Mobile Hotspot stays on and the watch joins it (Su: "connect the watch to the tablet's hotspot"). 0.1.x opened its own Wi-Fi Direct group, which made Android ask to turn the hotspot off: don't go back to that.
- Server, sound mixing and the pairing codes are tested on a computer. Not yet on real devices: Bluetooth pairing, the watch joining the hotspot, a real transfer, speed.
- Whether the hotspot is on comes from a message Android sends but doesn't document. If it never comes, the app just doesn't warn.
- The icon is temporary.

## Connection
Agreed with the Sound Lock thread. Change it here first, then tell that thread. Su never opens the watch's Wi-Fi settings. Nothing secret is in the code (the repo is public).

### 1. The Wi-Fi
- The tablet's normal Mobile Hotspot stays on, as Su set it. No Wi-Fi Direct at all.
- Draft 5: or both are on the same other Wi-Fi, such as the car's. The watch must know that Wi-Fi already ("Choose Wi-Fi" on the watch). The hint tells which of the two it is, and the address.
- Android gives apps no way to read the hotspot's name or password. So Su types them ONCE into Sound Sender (keep them in the app's private storage).
- The tablet's server listens on 0.0.0.0:47821 while something is waiting. It never opens or closes any Wi-Fi.
- The watch joins with `WifiNetworkSpecifier(name, password)` and talks to the network's DHCP server address, which is the tablet. WPA2 is tried first, then WPA3.
- Hotspot off: the tablet app says so and offers a button to the hotspot settings; the watch says "No tablet found / Is its hotspot on?".

### 2. Pairing, once, over Bluetooth LE
The watch cannot join before it knows the password, so the first hello goes over Bluetooth. Su sees the same as now: 4 numbers on the tablet, turned in on the watch. Both apps ask once for "Nearby devices".
- Tablet, while the numbers show (10 minutes, each number 1 to 23): advertise service `5e0c1a00-7a1b-4c53-9d2e-534c50414952`, with a GATT server. Same UUID with `5e0c1a01`, `02`, `03` for the characteristics:
  - `01` hello, read: the tablet's fresh P-256 public key, T (X.509 encoding, 91 bytes).
  - `02` proof, write with response: the watch's fresh P-256 public key, W (91 bytes) + proof (32 bytes). Wrong proof = GATT error 0x80; after 5 wrong ones the tablet makes new numbers.
  - `03` gift, read, only after a right proof and only once: 12 bytes IV + AES-256-GCM (16-byte tag) of `{"v":2,"ssid":"...","pass":"...","key":"<32 random bytes, hex>"}`. At most 512 bytes. `ssid` and `pass` are empty when there is no hotspot.
- Z = the raw ECDH secret. code = `04-18-09-21`. M = ASCII bytes of code, then T, then W.
  - proof = HMAC-SHA256(Z, "proof" + M)
  - gift key = HMAC-SHA256(Z, "gift" + M)
- The watch asks for MTU 247 first. Someone only listening learns nothing.
- `key` is used for X-Auth exactly as now. `/v1/pair` goes away.
- Hotspot name or password changed later: Su corrects it in the tablet's Settings and pairs again.

### The hint
While the server is open, and so every file is finished, the tablet advertises Bluetooth service `5e0c1a10-7a1b-4c53-9d2e-534c50414952`: main packet, low latency, not connectable, with manufacturer data for company 0xFFFF, 5 bytes: kind (0 = the tablet's hotspot, 1 = another Wi-Fi), then the tablet's IPv4 address in normal order. The hotspot wins when both are there. No data = the watch uses the DHCP server's address. The hint is quiet from the first good request until 10 seconds without one, and starts again when the address changes. The watch turns its Wi-Fi on when it hears it, and off after the last file. Only a hint: without it the watch tries the Wi-Fi once after 30 seconds, and X-Auth decides everything.

### 3. Fetching
HTTP on the tablet's address, port 47821, only while something is waiting to be sent.
- `GET /v1/list` -> `{"v":1,"items":[{"id","name","ms","bytes","sha256"}]}`
- `GET /v1/sound/<id>` with `Range`, so a broken transfer goes on where it stopped
- `POST /v1/progress/<id>` `{"saved":<bytes>,"done":<bool>}`; `done` only after the sha256 matches, and then the sound is off the list. The watch asks for the list again until it is empty. This moves the mercury on the tablet. The watch tells its progress every 5 seconds.
- One sound at a time: a new request for a sound closes the one before, and a sound that doesn't move for 10 seconds is cut off.
- Header `X-Auth: <unix ms>:<hex HMAC-SHA256(key, method + "\n" + path + "\n" + unix ms)>`. No clock check (the two clocks can differ); repeats are refused.

### 4. Files
`.m4a`. AAC up to 160 kb/s in stereo is copied as it is; anything else is converted to AAC-LC, stereo, 96 kb/s. Names are UTF-8 (Hebrew too).

### 5. On the watch
The watch app has to be open on "Get sounds" (after unlocking) for a transfer to start; it goes on in the background.
