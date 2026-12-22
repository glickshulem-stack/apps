# Chok L'Reb Yoel — NOTES

**Purpose:** Help Su keep up with Reb Yoel Lebovits' daily Chok L'Yisrael shiur (Yiddish) and catch up on missed ones.

**Source:** the public podcast feed `https://anchor.fm/s/10b182c00/podcast/rss` (same show YouTube Music uses). Never scrape batorah.com. The app downloads the feed when opened (at most hourly) and on "Check now".

**Decisions (Su, 2026-12-01):**
- Name "Chok L'Reb Yoel"; icon = Su's gold book-under-arch logo with its Hebrew lettering (logo.png), on navy. Navy & Gold look, no green.
- 0.1 audio only, played by the app's own media service (keeps playing with the screen off, lock-screen controls).
- Top card: today's shiur; if done or not out yet, the oldest unfinished one. Catch-up list newest first.
- First run asks "Where are you up to?" and checks off everything older.
- Controls: back/forward 15 s, speed 1/1.25/1.5/2x, saved spot per shiur, auto-check at the end + manual check.
- Daily reminder at a time Su picks (Settings), inexact alarm (may be a few minutes late).

**Files:** web screens `apps/shiur/` (VERSION in app.js) + APK `android/shiur/` (com.glickshulem.shiur; bridge `window.Shiur` in Bridge.java; PlayerService, Reminder, Store).

**Status:** 0.4.0 = big Today heading (weekday, פרשת X · Day N, English + Hebrew date), phone 'On top' player is part of the header and stays while scrolling, no Mark-as-finished button in the player; a congratulations (0.4.1: random good word from CHEERS list, e.g. 'Keep it up!'; Su disliked 'Yasher Koach') (confetti, Next button) pops up when a shiur plays to the end.
- 0.4.2: parsha names work with any spelling (Behaloscha) and format ("Naso I Day 5"); Naso I/II show as נשא א׳ / ב׳ weeks.
- 0.4.3: "Leil Shishi" episodes sit inside their week and show as ליל שישי; weeks grouped by Hebrew name.
- 0.4.4: all titles in Hebrew letters (days יום א׳, trailing-dash old titles, known specials like ט״ו בשבט); special shiurim stay inside their week. Su 2026-12-01: NO English at all, app in Yiddish + Hebrew (language choice asked).
- 0.5.0: whole app in YIDDISH, right to left (Su chose "Yiddish only", no English, no switch). Fonts Heebo + Frank Ruhl Libre. Home-screen name חק לרבי יואל. Notifications in Yiddish. Player controls + seek bar stay left-to-right.
- 0.6.0: third tab אלע (all weeks, finished or not); each week shows a gold ring that fills with N/M inside, full week = gold ✓ (Su picked style 1; weekRing() WEEK_STYLE also has pie/pieces/dots).
- 0.6.1: "N וואכן צוריק" instead of "פאר N וואכן" (Su).
- 0.7.0: 🎬 video button in the player (YouTube playlist PLkqsieKju8FWJMES7La9-yR-4DiiLVLNQ, official IFrame player). Video found by episode number: playlist ids via hidden player getPlaylist(), titles via oEmbed (Bridge.ytTitle), step to "(Ep. N)". Screen off -> native audio from the video spot; screen on -> video continues. Embed blocked (101/150/152+) -> opens YouTube app. Fullscreen supported. Untested on device.
- 0.7.0 worked on Su's phone. 0.7.1: YouTube controls off (controls:0 etc.), our cover + gold buttons drive the video, ⛶ full screen; native audio preloaded paused at the video spot (PlayerService PREP, every 15 s) so screen-off switch is quick; speed kept after screen off/on.
- 0.7.2: Su disliked own controls on the video; back to YouTube's own look/buttons (0.7.0 style), keeping audio preload + speed fix.
- 0.7.3: speed set in YouTube's own ⚙ is remembered (onPlaybackRateChange -> app speed + audio); YouTube's own reset to 1x right after start/screen-on is ignored (vidQuiet 4 s).
- 0.7.4: Su: still 1x. Quiet window also after every buffering/playing state + 700 ms watchdog that re-applies speed when YouTube drops it.
- 0.7.5: Su: still 1x after screen-on. YouTube resets speed when it restarts; 1x is refused for 30 s after screen-on and speed is re-applied several times.
- 0.7.6: Su: still 1x. Likely YouTube plays 1x while REPORTING the chosen speed, so setPlaybackRate(same) is a no-op. vidNudge() sets 1x then back; watchdog measures real pace for 60 s after screen-on and nudges if ~1x.
- 0.7.7: tapping another day while a video is open switches the video (and card) to that day; audio if it has no video.
- 0.7.8: progress bar + times shown under the video too (Su); "audio only" button keeps playing from the same spot.
- 0.8.0: tablet "Library" (>=860px): no header; weeks panel (ring 2/6, gold name, Hebrew date range, ⚙ + version at the bottom); middle = title card (today's day big) + chosen week's days newest first (letter box, gold progress line, playing row glows); left = player card (logo or video, ▾ speed button with list 0.75-2x, 🎬/🎧) + big gold logo. Tablet opens video or audio like last time ('shiur-mode'). Phone unchanged.
- 0.8.1: today card top-left above player; middle title = chosen week only; settings: ⚙ title only, modern Yiddish wording, 'וואו איך האלט' removed, phone-player choice hidden on tablet.
- 0.8.2: day names come from the title (feed posts Sunday's shiur Saturday night, so it said שבת קודש); 'היינט' uses it too. Reminder says which shiur: 'פרשת מקץ · יום ה׳ · ל׳ כסלו' (Su picked style 2); app sends parsha names to Android (S.setNames), Reminder.java reads the feed.
- 0.8.3: reminder days (Su picked style 3): day buttons א-ש (default Sun-Fri) + switch 'נאר ווען ס׳איז דא א נייער שיעור' (skips if feed has no shiur for today in last 36h; reminds anyway if feed unreachable). Row title now just 'דערמאנונג'.
- 0.8.4: same shiur in Yiddish + English (title has 'English', shares a Hebrew word, within 1.5 days) = one row with אידיש/English buttons (Su picked); choice remembered in 'shiur-lang'.
- 0.8.5: video fix: findVideo steps inward when a playlist end is a special video without '(Ep. N)' (that hid 🎬 on all days).
- 0.8.6: special shiurim (no known parsha) join the current week instead of naming one; their video is found by a shared Hebrew word among the newest 10 playlist titles (English version matches English titles).
- 0.8.7: a special posted in a newer week (Sat night = Sunday) starts that week, named by the next parsha (PARSHA_ORDER).
- 0.8.8: today card shows the new week's parsha on Sunday before its first shiur is out (todayParsha).
- 0.8.9: 🔍 search (next to ⚙, phone + tablet): 3 scroll wheels פרשה/טאג/יאר, results play on tap. Video/audio = two-part gold switch like אידיש/English.
- 0.9.0: video keeps screen on; 5 s after last touch screen dims to saved level (default 30%); touch = normal again. Full screen: swipe up/down on left third sets the level (gold bar). MainActivity.dispatchTouchEvent + S.vidPlaying. Search wheels follow year: parshas of that year only, days = what the week has (ליל שישי, extras ★, no שבת). Old videos: S.ytSearch fallback (playlist API gives only 200; untested here, YouTube blocked).
- 0.9.1: parsha wheel newest on top, opens on current week; search play jumps tablet to that week; specials video search uses English words too; ytSearch uses desktop browser UA + consent cookie.
- 0.9.2: parsha wheel by real date (newest top; Tishrei האזינו at bottom of year); extras short label "★ ואני".
- 0.9.3: phone player 🎬/🎧 switch full width, equal halves, gap above speeds. Video for Va'Ani confirmed working (Su screenshot 2026-12-21).
- 0.9.4: paused old shiur stays in the player (pickTop keeps st.id when paused mid-way, even if marked done).
- 0.9.5: after restart, last played shiur paused mid-way returns to the player (lastPlayed fallback in pickTop).
- 0.9.6: phone resume bar (mini) in every player style, shows last played even when paused/after restart; ▶ resumes it.
- 0.9.7: headphone (AirPods) button after a pause with the screen off: service stays foreground 10 min after pause; after that MediaButton receiver restarts it with the last shiur (Store.last*). Not tested on a real phone here.
- 0.9.8: phone sideways (landscape, height under 500px): video/logo on the left, all controls on the right (Su picked 1 of phone-sideways.png). CSS only, end of app.css.
- 0.9.9: audio raised to the video's loudness (Su: the louder one sets the level). Loud.java: video = loudnessDb from the YouTube watch page, audio = 4 x 8 s decoded and measured (Meter.java, checked against ffmpeg ebur128); LoudnessEnhancer, max +12 dB, never lowers. YouTube cannot be raised past its max.

Before:  0.3.0 = parsha names in Hebrew letters (day in English), Today's shiur + 'Up next' (oldest not finished) pinned on top, phone player choice in Settings (Small bar [default, ✕ closes] / Tap to open / On top), background fills the screen.

Earlier:  0.2.0 = painting background (bg-painting.jpg, Su picked option 1 of 3; based on the shiur video room's canvas art), main list shows ONLY this week (+ today's/next pinned), 'Previous weeks' button opens older parsha weeks as fold-out rows, 6 more each time you scroll, back to Ep. 1. New look (Su picked option 3 'Simple list + player'): tabs To listen / Finished, card rows with progress ring + check, today's (or next) pinned with gold frame; phone = player sheet at the bottom that opens full size; tablet = list left, big player with logo right. 0.1.0 Su disliked the look.

**To-do (one at a time):**
- DONE 0.8.0: tablet redesign "Library" (Su picked 2026-12-01): painted background, weeks down the right with rings (lighter, see-through panel), chosen week's days in the middle, video + player + speed button (opens a speed list) + audio-only in one card on the left, full gold logo under it, settings in the top-right corner. Picture: project files shiur/tablet-library-2.png.
- Then: make the phone look better.
- Later: calendar view (Su 2026-12-01): which days done, missed, or had no shiur.
- Later: "Catch-up program" in Settings ("Did you miss shiurim?"): each day plays that day's shiur together with missed ones. Setting for order: this week's missed days first (Sun, Mon, Tue before Wed) and only then older missed weeks.

**Bugs:** none known yet.
