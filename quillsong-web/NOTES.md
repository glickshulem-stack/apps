# Quillsong reading website — notes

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

## Status
- 0.1.0 gatekeeper (API) only; the page is a placeholder. Next: library + reader page after Su picks the looks, Studio "Readers" list, Upload button in the Recorder.
