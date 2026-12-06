# Quillsong Recorder — notes

## What it does
A Windows program for Su's PC. Su drops in a book (EPUB, PDF or Word) and it records the whole book with a natural AI voice on Su's graphics card (RTX 5070), plus the time of every sentence and word. It is step 1 of the Quillsong reading website: the website will play this audio and light up the words.

- Fish S2 Pro and Higgs are not in CrispASR, so they can't be added this way.
- Download: https://github.com/glickshulem-stack/apps/releases/latest (file `QuillsongRecorder.exe`, tag `recorder-v<ver>`), built by `.github/workflows/build-recorder.yml` on Windows when `recorder/` changes on main.
- First run downloads into `%LOCALAPPDATA%\QuillsongRecorder`: the CrispASR engine (Windows CUDA zip from github.com/CrispStrobe/CrispASR releases), ffmpeg (BtbN build) and the Voxtral voice (`cstr/voxtral-4b-tts-GGUF`, Q8_0 4.3 GB).
- The engine runs as a local server (`crispasr --server --backend voxtral-tts`, port 18765); the window is a local page opened in Edge app mode.
- Output: `Documents\Quillsong Books\<title>\` = `book.json` (title, author, chapters, durations), `chNNN.m4a` (AAC mono 96k, Su chose High), `chNNN.json` (paras → sentences {t text, s start, e end, w word [start,end]}). Word times are spread by word length inside each sentence (sentence times are exact).
- Stops itself ~45 s after the window closes if nothing is recording. Drop the same book again to continue where it stopped.
- Log: `%LOCALAPPDATA%\QuillsongRecorder\log.txt` + `engine-log.txt`; "Copy log" button in the window.

## Su's decisions (2026-12-04)
- Takes EPUB, PDF and Word. A window you drop books into with gold progress bars. High audio quality.
- Voice: Hannah (Kokoro) rejected as too weak. Su wants Fish Audio S2 Pro and Voxtral; both need more than 12 GB, so 0.1 uses a compressed (Q8) Voxtral. Fish may come later.
- Licenses are non-commercial (fine for private sharing).

## Status
0.1.0: Voxtral only. Su found the Voxtral voices bad ("so stupid").
0.3.3: removed the 4 voice ideas (Su).
0.4.0: control room. Sign in with the App Vault Studio email + password (cloud.py, Firebase app-vault-962b9, only refresh token kept). Finished books upload to the website by themselves (book.json last). Voices tab: Put on website (sample "Hi, I am <Name>..." to _voices/). Readers tab (approve/decline/remove), Requests tab (Record this downloads the reader file, records, uploads, marks done). Needs the Firestore rules pasted.
0.4.1: Update button. Checks GitHub releases (recorder-v*) at start + every 6 h; gold "Update available" in the header downloads the new exe and a small update.bat swaps it in and restarts (refused while books record).
0.4.2: sign-in errors say what Firebase really said (with its code); email/password trimmed.
0.4.3: fixes crash after self-update (new copy inherited old _MEI temp folder; Popen env cleaned + PYINSTALLER_RESET_ENVIRONMENT=1). Installs itself to %LOCALAPPDATA%\QuillsongRecorder (version.txt) with Start menu + Desktop shortcuts and removes QuillsongRecorder*.exe from Downloads.
0.4.4: shows in Windows Settings > Apps (HKCU Uninstall key, uninstall.ps1 removes exe + shortcuts, keeps voices/models/books).
0.4.5: sign-in no longer signs out when the readers list is refused (rules not pasted made sign-in look like it failed); Forgot password button (sendOobCode); big red error box.
0.4.6: Rename button on voices (renames files; if on the website, removes old sample and re-makes "Hi, I am <new name>").
0.4.7: dropped books wait (status ready) with a voice picker + Start; Pause/Resume/Stop/Remove per book (Remove deletes half-made recordings); update check every 30 min + click the version label to check now.
0.4.8: X while a book records asks first (pywebview closing event); unfinished books saved in queue/ (source file + queue.json) and carry on by themselves on next start, also after a crash/restart (finished chapters kept, the current chapter restarts). Reload button in the header.
0.4.9: Power setting Gentle/Normal/Full speed (1/2/4 sentences sent to the engine at once, settings key power, changeable mid-book); Graphics card line (nvidia-smi: use %, temp, fan, memory, watts); job buttons no longer re-rendered every second (clicks were lost), button shows … at once, Starting…/Waiting in line (Nth).
0.5.0: one book in several voices (tick voices before Start; local OUT/<book>/v/<Voice>/, cover at OUT/<book>/cover.jpg; uploads to <bookId>/v/<Voice>/..., book.json last; remove one voice = DELETE /api/book/<id>/v/<Voice>). Per-book "Publish when done" tick (job.publish). ▶ Listen to chapters in Your books before publishing (/bookfile). PC kept awake while recording (SetThreadExecutionState, screen may sleep).
0.5.1: header shows the update check result ("Checked HH:MM · newest" or the error); log line per check.
0.5.2: BUG FIX: 0.5.0 moved recordings to v/<Voice>/ so books started before lost progress; adopt_old_chapters() moves old top-level chNNN made in the same voice into the voice folder. Update allowed while recording (asks, saves queue, carries on after restart).
0.5.3/0.6.0: update check backup via raw VERSION (API limit 60/h); result shown as text. 0.6.0: Voxtral removed (Breeze only, Su). "Two books at once" = second Breeze server (ENGINE2, port +1, engine2-log.txt), second worker; if it does not fit in VRAM it says so and keeps one. Power setting removed (the engine server handles one request at a time: model_mutex).
0.6.1: "Publish each chapter as it's done" (job.live, class Live): book.json with all chapters pending + cover at start, then per chapter m4a+json then book.json (pending entries carry ready ms, top recording+eta), final book.json without them. Worker takes a job under LOCK (two engines never take the same book).
0.6.2: tidy book card (voices dropdown with ticks, Website dropdown: each chapter / whole book / not yet); live publishing can be turned on mid-book; chNNN.draft.json text for pending chapters (book.json pending entry "draft"); omnibus EPUB split into its books via TOC (books._omnibus_parts) -> one job per part, book.json "series" {id,title,number,of}.
0.6.3: adding a book shows "Reading X (N MB)…" then success or the error inline (alert() is invisible in the pywebview window, so all alerts became an on-page toast).
0.5.3: update check has a backup (raw recorder.py VERSION + check the release file exists) for when the GitHub API refuses (60/hour limit); result shown as text (pywebview may hide alert()); Reload also checks.
0.3.2: setup bar shows the voice download (watches the models folder size).
0.3.1: Breeze download needs license acceptance: window shows the terms + "I accept" (saved as breeze_license in settings, adds --accept-license other) or "Use Voxtral instead". Setup runs one at a time (SETUP_LOCK).
0.3.0: its own window (pywebview) with its own taskbar icon you can pin, not an Edge window; log opens in a panel with Close + Clear the log; lines that could not be read are listed on the book card.
0.2.1: a sentence the voice can't say (empty audio) is retried with small rewordings, then skipped with a short pause, instead of failing the book (Su's first real run: Voxtral ran fine on the 5070 at ~5x real time, ch4 failed on one sentence).
0.2.0: two engines, switch at the top: **Breeze TTS 2** (default, `bt2-tts`, Q8 auto-download into %LOCALAPPDATA%\QuillsongRecorder\models) and Voxtral. Breeze has no ready voices: Su makes one from a description (Make a new voice, 4 ideas), it plays a sample, Keep saves it as voices/<Name>.wav + .txt, and every sentence is then cloned from that sample so the voice stays the same all book long. Text is made speakable first (books.speakable: Mr. → Mister, years, numbers, %, $). Tested here with a stand-in voice only.

## To-do
- Su tests 0.1.0: setup, voices, one chapter.
- Then step 2 (Cloudflare R2, private), step 3 (website with sign-in + approval).

- 0.6.4: one copy only (Windows mutex), update check at most once a minute, GPU reading cached, Resume/Pause show at once, back to one engine (two engines on one card measured no faster), small downloads shown in MB, live draft upload failures logged and skipped. The "bad name" 400 was the website not yet accepting draft files (fixed on the site 05:32 UTC).
- 0.6.5: reader messages (bookRequests title "💬 Message") shown as messages in Requests, with a Read button.
- 0.6.6: ⬆ Upload now (finished chapters go up while recording/paused), switching to one book at a time pauses the engine-2 book with a note and resumes it when the other finishes, time left from real speed this run.
- 0.7.0: tabs Books (cover grid, Listen/Upload/Delete with tap-again confirm) + Recording (queue, GPU, engines); last chapter retried before final book.json and job shows Done without waiting for uploads; series-in-one-file whose chapters are whole books split at "Chapter N" lines (_split_giant).
- 0.7.1: installs as a folder (%LOCALAPPDATA%\QuillsongRecorder\app, release asset QuillsongRecorder.zip from a PyInstaller onedir build) so starts/updates skip unpacking. The one-file .exe is still released: it fetches the zip once and hands over. Updates in folder mode swap app-new -> app via update.bat.
- 0.7.2: EPUB pictures kept (books.IMG paragraphs) -> <voice folder>/img/iNNN.ext, chapter json paragraph [{"img","t":"","s","e","w":[]}], uploaded as <id>/v/<Voice>/img/<f> (website thread adds Worker key + display). Chapters already recorded in any other folder (same voice, same title + first words) are reused instead of recorded again (reuse_index), e.g. after splitting an omnibus.
- 0.7.3: safer folder detection (_MEIPASS inside exe folder) and the one-file copy never hands over to itself or twice (QR_HANDED), after Su reported 0.7.2 not opening.
- 0.7.4: one-file copy runs where it is (no hand-over to the folder copy) until the start problem on Su PC is understood; start/crash lines in log.txt.
- 0.7.5: root cause of "no window" (since 0.7.0): the window never loaded, and another copy checking /state kept it alive 45 s. Now only the page (/state?ui=1) counts, a second start POSTs /focus (show/restore), and if the page never loads in 30 s an Edge app window opens. Update restarts go through explorer.exe.
- 0.7.6: the zip (folder version) can be unzipped anywhere and run: it copies itself to %LOCALAPPDATA%\QuillsongRecorder\app and starts from there. Give Su the zip when Windows flags the one-file exe as a virus (PyInstaller false positive).
- 0.7.7: no more .bat that moves/deletes the program in folder mode (looked like malware to Windows Defender, which flagged 0.7.5/0.7.6 downloads). Update: new copy starts from app-new with QR_SWAP, waits for the old one, copies itself to app\ and starts it.
- 0.7.8: real cause of "never opens": load_queue (re-reading queued books like the 17 MB Harry Potter) ran before the window and took >45 s, so the watchdog quit and later starts hit the one-copy lock. Now the queue loads in the background (queue_saver starts only after it), the watchdog only quits after the page was seen, and a start from the unzipped folder first checks for a running copy.
- 0.7.9: queued books are not parsed at start (queue.json keeps title/chapters; record() reads the file when the job starts), so the server answers the window at once; Edge fallback only after 90 s without the page.
- 0.8.0: new icon (Su picked "Quill + sound waves", navy tile with gold border).
- 0.8.1: "Drop a book here" moved to the Recording tab (Su).
- 0.8.2: own window failed in the folder version because unzipped files carry the internet mark (Zone.Identifier) and .NET refused Python.Runtime.dll -> Edge fallback. Now unblock_files() strips the mark before importing webview, and PYTHONNET_RUNTIME=netfx.
- 0.8.3: add_pictures(): chapters recorded before pictures were kept get picture paragraphs inserted (text timings unchanged) when the book is added again and started; no re-recording.
- 0.8.4: series show as ONE stacked tile in Books ("3 books"), tap opens Part 1/2/3; pages with only a picture are kept (joined to the next chapter), each part uses its first picture as cover; website storage line (GET /api/usage, cached 5 min).
- 0.8.5: Harry Potter vanished because 0.7.9 updated while 0.7.8 was still reading the queue and saved the list without it. Now save_queue waits until the list is read; recover_dropped() shows any kept book file missing from the list as Stopped (Start carries on in the voice folder it already has).
- 0.8.6: Reload keeps the current tab (#tab in the address).
- 0.8.7: reuse picks by matching text length and never one source twice (AR Part 2 ch020 / Part 3 ch014 had got ch015); repair_series() at start re-copies part chapters from the unsplit folder by position and re-uploads online parts. A book re-added while its unsplit folder has chapters but no book.json stays unsplit in that voice (resume_unsplit). Unfinished folders show in Books.
- 0.8.8: PDFs: nested contents list -> parts (books), pictures (pypdf page.images, needs Pillow; first-page jpg = cover; repeats skipped). Any format: chapter numbers restarting at 1 = new book (_split_restarts). Slicer cuts new chapters out of older bigger recordings in the same voice (paragraph text match, ffmpeg -c copy), so HP giants are reused. Chapters whose text no longer matches go to v/<voice>/old/. Finished books keep source.<ext> in their folder. Series parts get their own cover (first picture inside, part_cover at start, re-uploaded).
- 0.8.9: a job from before splitting (part None, book has parts) becomes one job per book on Start/Try again; chapter with no sentences writes 0.5 s silence (was "sampling rate not specified").
- 0.9.0: Books = wood shelf (Su approved recorder-shelf-2.png): covers at true shape (img, no crop), series stack shows Book 1 cover, tap = panel with Change cover (GET /bookpics, POST /cover?id=&pic= or raw photo body -> set_cover writes top cover.jpg, book.json own_cover, uploads if online). Unfinished shows real hours.
- 0.9.1: covers all one size again (150x225, Su: not shaped by the photo); full titles under books; shelf hides the whole-book folder a series was cut from and unfinished folders of books still in the recording line.
- 0.9.2 (Su): Books tab = finished books only; website = finished books only (live chapter uploads off, unpublish_unfinished at start); Change cover lists real front covers first (@book cover-book.jpg saved at record, @now, series covers); own cover (.own_cover marker) never overwritten by recording.
- 0.9.3: one long even shelf per row (rows built in JS by width, plank behind covers); open series has "Change series cover" (OUT/<sid>/series-cover.jpg, GET/POST /seriescover; local only, website not yet).
- 0.9.4: every cover pinned to the bottom of a fixed 225px box so all books stand exactly on the plank.
- 0.9.5: sync_online() (POST /api/session -> key, GET /api/books) at most once a minute when Books loads: online marks follow the website. Series cover uploads to R2 <seriesId>/cover.jpg (website thread asked to show it on series stacks).
- 0.9.6: "Upload series" in an open series uploads all its finished books not yet online.
- 0.9.7: "..."/"…" spoken as a comma (speakable), sign-only sentences silent; say_robust rejects babble (clip > max(8, chars/12*3+3) s). PDF chapters carry "layout" (fine paragraphs: line < 70% of a full line ends it); recording keeps old paragraphs (slicer match), relayout() regroups words by word timings at book end. "Fix reading" (per book / all): relayout from kept source.<ext> + re-say babbled sentences spliced into the m4a, re-upload if online.
- 0.9.8 (Su: nothing spoken for dots/lines/signs): speakable strips sign runs and dash lines; babble limit chars/15*2+1.5 s (recording + Fix); sound on a no-word sentence > 0.5 s becomes 0.3 s silence.
- 0.9.9: Fix all marks every book "Waiting to be fixed" first (books are fixed one after another); opening a book/series draws from the last list (drawBooks) instead of asking the PC; /books cached 2 s (cleared on any POST).
- 0.10.0: progress bar under the header on every tab (STATE.progress): update download (no longer touches setup stage) and Fix reading in all books; engine runs at below-normal priority so the window stays smooth.
- 0.10.1: neater opened book (drawer: cover, chips, pill buttons, 2-column chapters, show all) and series card (chips, Series cover / Upload series pills, ✕), Su approved recorder-expand.png.
- 0.11.0: "Add a ready recording" (Recording tab): book + audio files + narrator name -> /readyfile uploads to HOME/ready/<job>, /readystart runs make_ready in its own thread: CrispASR parakeet (-m auto, -ojf) per 10-min piece -> words with times, in-order walk alignment to book words, sentences timed, chapters cut from the concatenated audio (engine "ready", voice = narrator; several narrations = several voices). Fix reading never re-says ready books. Untested on real audio/GPU.
