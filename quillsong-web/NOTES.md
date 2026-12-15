# Quillsong reading website — notes

## Su's rule (2026-12-13)
- Never ask "put it live?". When an update is ready, merge + deploy, then tell Su it's live with a short test list.

## What it is
An invite-only website where approved readers read Su's books with the audio the Quillsong Recorder made on Su's PC. The sentence being spoken lights up (only the sentence, never single words). Readers can skip back/forward, tap a sentence to jump there, stream or save a book for offline, and add the site to the iPhone home screen.

## How it works
- One Cloudflare Worker named `read` (`worker.js` + the page in `site/`), deployed by `.github/workflows/deploy-quillsong-web.yml` with the repo secrets `CLOUDFLARE_API_TOKEN` + `CLOUDFLARE_ACCOUNT_ID`. Address: `https://read.<subdomain>.workers.dev` (the workflow summary prints it).
- Books are in the PRIVATE R2 bucket `quillsong-books`: `<bookId>/book.json`, `chNNN.json`, `chNNN.m4a`, `cover.jpg` (format in `recorder/NOTES.md`). `index.json` = library list, rebuilt when a `book.json` is uploaded. `_secret` = key for reader keys (made on first use).
- Sign-in: Firebase `app-vault-962b9` (same project as App Vault), anonymous sign-in + name. **Separate books-only list** `readers/{uid}` (Su's choice), approved in Studio. `POST /api/session` checks the Firebase token and the reader's status and hands out a 14-day key; files are fetched as `/f/<book>/<file>?k=<key>`.
- Su = whoever can list `members/` in Firestore (only Su's email/password account can). Only Su can upload (`PUT /api/upload/<book>/<file>`) or delete (`DELETE /api/book/<book>`).
- Rules for `readers/` are in `firebase/firestore.rules`; Su pastes them in the Firebase console.

## Su's decisions (2026-12-04)
- Storage: Cloudflare R2, private. Invite-only (books may be copyrighted).
- Sign-in: separate books-only approve list.
- Reader looks: all three (Navy & Gold, Paper page, Night glow) as a choice in Settings. Default: asked.
- Highlight only the sentence being read.

## Pages (site/index.html, VERSION shown in Settings and the join screen)
- Join (name + note → readers/{uid} pending, anonymous sign-in) → Waiting (opens the library by itself when approved) → Library.
- "I'm the owner" on the join screen = Su's Studio email/password (owner sees everything, can request too).
- Library: Continue card + Wood shelves (default, no progress bars) or List (progress, ✓ Saved). More: Voices, Request a book.
- Reader: looks Paper page (default) / Navy & Gold / Night glow; only the current SENTENCE lights up; tap a sentence to jump; ↺15, ⏮ sentence, play, ⏭ sentence, ↻15; drag bar; Aa sheet = text size + speed (0.8–2×); ☰ chapters; ↓ saves the whole book (Cache Storage 'qs-books-v1', sw.js serves byte ranges offline). Lock-screen controls via Media Session. Position saved per book in localStorage.
- Voices: plays _voices/<Name>.m4a from _voices/voices.json. Request a book: from library (other voice) or new title + voice + note → Firestore bookRequests (status new/done/declined), "My requests" list.
- Local test: a tiny node server that serves site/ + /api/books + /f/ from a folder, open /?dev=1 on localhost (skips sign-in).

## Status
- 0.1.0 gatekeeper (API) only.
- 0.6.0: several voices per book: Recorder uploads each voice to <id>/v/<Voice>/ (book.json last); index.json books[].voices = [{name,path,duration,chapters}]; reader shows a 🎙 voice chip above the bar when 2+ voices, switching keeps chapter + sentence number. Lock screen: Media Session position state + seekto; on screen-on the page jumps to the sentence being read. DELETE /api/book/<id>/v/<Voice> removes one voice.
- 0.5.0: paper page turn (two layers #layT/#layU + #fold strip, clip-path at the fold line, follows the finger, 650 ms auto turn); speed has its own button (shows 1×) next to Aa; Reload button (⟳) on the library.
- 0.4.0 (Su 2026-12-04): book opens on its cover page; text laid out in pages (CSS columns), swipe/arrow keys to turn, "Page X of Y" per chapter, page turns by itself while reading (6 s after a manual turn); worker finds covers on Open Library for books without one (on book.json upload, and POST /api/covers when the owner opens the site); Settings › Saved on this phone shows book count, total MB and MB per book.
- 0.3.0: readers can attach their own book file (EPUB/PDF/Word ≤95 MB) to a request → R2 `_inbox/<uid>/<time>-<name>` (PUT /api/inbox/<name>?k=); Su downloads with GET /api/inbox/... Studio 0.21.0 People tab + Studio app 0.8.0 notifications show readers + requests.
- 0.2.0 (2026-12-04): the whole reading site + voices/requests; worker 0.2.0 voice files. Recorder (other thread) will: sign in as Su, auto-upload finished books, upload voice samples, show readers + book requests with Approve/Decline. Su must paste the new Firestore rules (readers + bookRequests).

## 0.7.0: books go live while recording
- Recorder re-uploads book.json after each chapter. Unrecorded chapters: {title, pending:true, ready:<epoch ms>}; top level recording:true + eta while any are pending.
- Worker index passes pending/ready/recording/eta through. Site: "Recording" ribbon and "N of M chapters ready · done in about X" in the library, a "being recorded, ready in about X min" page for pending chapters (checks every 45 s and starts by itself), dimmed chapters in ☰, Save is off until recording finishes.

## 0.8.0: real book pages, drafts, series, per-book settings
- Page turn = StPageFlip 2.0.7 (MIT, site/page-flip.browser.js). paginate() cuts the chapter into page divs sentence by sentence, splitting sentences by words at page ends (split parts share data-i; cur.els[i] is an array). Upright = one page, sideways = two-page spread (usePortrait false), compact one-row player when sideways. Taps/edge swipes via pointer events (StPageFlip blocks touch clicks).
- Pending chapters with "draft": "chNNN.draft.json" show their text with a "being recorded" note; when audio arrives it starts at the first sentence of the page being read.
- Books with "series": {id,title,number,of} group into one stack on the shelf -> series screen (partName() strips the omnibus title).
- Speed + text size saved per book in localStorage qs-bookPrefs; new books start at the defaults.
- Voices + "Message or request a book" moved to Settings › More. A message = bookRequests doc with title "💬 Message", text in note (no rules change).

## 0.9.0: full-screen book
- Top bar + player float over the book (absolute) and hide after 4 s (#reader.immersive); single tap in the middle toggles them, tap the side 18% = turn page, DOUBLE-tap a sentence = read from there.
- No more auto-return after 6 s: turning away sets pager.browsing and shows "↩ Back to reading"; turning back yourself clears it.
- Book look: leather cover behind (#book::before), page-stack edges (#book::after), lighter cream paper, soft fold at the spine. Pages lift from the bottom corner.
- Rotation: re-cut pages when pageSize() changes (resize + orientationchange + visualViewport, checked at 250 and 800 ms).
- 0.9.1: we drive StPageFlip ourselves (useMouseEvents false): swipe direction decides next/back from anywhere; slow drag curls (move x2.2), release past 40px finishes. touch-action none + overscroll none (no page scrolling). Page numbers count through the whole book (other chapters estimated from their audio length until opened).
- 0.9.2: faster page turns (420 ms) and chapter loading (whole paragraphs measured at once).

## 0.10.0
- Swipe anywhere turns the page; tap anywhere shows/hides bars (side taps removed).
- Pinch = text size 12-40 (setPref, preview by scaling #book). Aa and speed sheets have slider + −/+ (speed 0.5-3 in 0.05 steps).

## 0.10.1
- Chapter change is a real page turn: bridgeFrom(dir) keeps copies of the old page(s) in the new book for one flip, then the book is rebuilt without them (pager.bridging blocks goPage meanwhile).
- Pictures: paragraph [{img:'img/i001.jpg',s,e,w:[]}] -> figure.pic; files <id>/v/<Voice>/img/iNNN.(jpg|png|gif|webp) (worker IMG_RE, also <id>/img/). picsReady() loads them before pages are cut; max height 80% of page.

## 0.10.2
- Swiping the last page curls into the next chapter: prefetchNext() loads the next chapter's text, addAhead() appends its first page(s) (pager.extra, pager.real = real count), flip onto them -> enterAhead() opens that chapter quietly.
- Worker GET /api/usage (Su only): {bytes, objects, books:{id:bytes}} for the Recorder's storage line (10 GB free tier).

## 0.11.0
- Settings > Books on the website (owner only): storage used (/api/usage) and Remove per book (DELETE /api/book/<id>, same as the Recorder).

## 0.11.1
- Owner book list: covers, series grouped (parts in order, Remove all), storage bar.
- Series cover: Recorder uploads <seriesId>/cover.jpg; reindex adds series.cover; series stack + owner list use it. Cover upload re-indexes.

## 0.11.2
- Owner list: series folded by default, tap the series row to open (openSer set).

## 0.12.0
- Press and hold a sentence (500 ms, no movement) = seek + play from it, gold flash (.s.held). Text selection/callout off on pages. Double-tap still works.

## 0.12.1
- Back a chapter (atEnd) starts audio at the first sentence of the landed page.
- Pause/Play (button + lock screen): userPause stores the sentence start (resumeAt), userPlay seeks back to it.
- Chapter JSON cached (getJSONc); previous chapter prefetched on the first page so the curl back starts at once.

## 0.12.2 (Su: page turns must never change the reading)
- cur.ach = chapter being read, cur.asents its sentences; cur.ch = chapter shown. Swiping across chapters = loadChapter(..., viewOnly) (audio untouched). Back to reading shows when cur.ch != cur.ach. Audio end while browsing: playAudioOnly(next). Hold/double-tap in another chapter starts reading there. Chapter list still moves the reading.

## 0.12.3
- Play after a long pause (lock screen/earbuds): if the phone dropped the audio, userPlay reloads it (fresh key) at the same place and plays; error retry keeps playing (wantPlay). mediaSession.playbackState kept in step. Continue card play button opens and starts the book.

## 0.13.0
- Leaving the book no longer pauses. Continue card play = openBook(id, true, bg) -> playAudioOnly(ch, t) without pages; card shows Playing + pause icon (updatePlay). Opening the book while it plays shows the chapter being read (view-only) without restarting the audio.

## 0.13.1
- Chapter list shows a small 'Chapter N' above each named chapter.

## 0.13.2
- Audio end: playAudioOnly(next) first, then the page turn (view-only load). Before, the voice waited for the next chapter's pages and pictures, which could stop playback in the background.

## 0.13.3
- Book's own chapter numbers: chapterHTML reads 'Chapter N' in the first 4 lines, stores offset per book (localStorage chOff); chapter list, top bar and Continue card use it (top bar drops 'of N' then). Our h3 title is skipped when the book's opening lines already have it.

## 0.14.0
- Download the book: Recorder uploads <bookId>/source.(epub|pdf) or <seriesId>/source.* (PUT /api/upload, re-indexes). Index book.source {id,name,whole}. Button at top of the chapter list; /f/...&dl=<title> sends it as an attachment.

## 0.15.2 (Worker)
- Removed readers shut out: owner PUT /api/upload/_access/revoked.json ({uids,at}, written by Recorder 0.15.5); checkKey + /api/session refuse those uids (cached 45 s). File is not downloadable.

## 0.15.1
- Chapter end when the next chapter is still pending (being recorded, or the open book list is stale): open it with the "ready in about X min, starts by itself" page instead of silently stopping.

## 0.15.0
- Sleep timer (Su picked moon button): ☾ next to 1× opens "Stop reading after" Off/15/30/45/60 min/End of chapter/End of book; label shows minutes left. Not saved across reloads. End of chapter loads the next chapter paused (playAudioOnly stay).

## 0.14.5
- Any page turn the reading did not make itself (goPage stamps pager.auto) counts as browsing, so "Back to reading" shows when paging forward too.

## 0.14.4
- Chapter end: playAudioOnly starts the next chapter's sound at once (before loading its text) + one retry, so a screen-off phone keeps reading to the end of the book.

## 0.14.3
- Upright phones: StPageFlip flipPrev does nothing in portrait, so back turns (chapter bridge + quick flick) play a scripted finger swipe from the left edge (flipBack). renderPages never opens on the next-chapter preview page. DEV: window.__q = {pager, cur}.

## 0.14.2
- Saved chapter numbers reset when a book is re-uploaded with a different chapter count; Timeline/Who's Who etc. get no number.

## 0.14.1
- Book's own chapter numbers now stored per chapter title (localStorage chNums[bookId][title]); unopened chapters count from the nearest known one. Replaces the single chOff, which could flip and broke after re-uploads.
