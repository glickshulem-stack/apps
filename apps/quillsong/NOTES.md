# Quillsong — notes

## What it does
A book reader with lifelike page turns and two pages side by side on the tablet. Opens PDF, EPUB, Word and text files and reads them aloud in a natural offline voice, highlighting each word.

- This is Su's own app with its own signing key. Its source code is not in this repo (only the icon is here).
- New versions are added through App Vault Studio (+ Add app).

## Current version
1.9.4 (in Studio, Su tested 2026-11-30: works perfectly): a collection EPUB (several books in one file) is found from its table of contents (top level, level under one wrapper, or entries named Book/Volume/Part N) and offered to split; split books share the file (Book.first/last = spine range) and become a numbered series. Manual: hold book > Split > tick where each book starts. 1.9.3: books stand on a warm wood plank under each row (Su's pick; colors and background unchanged; darker wood in night theme). 1.9.2: EPUB series are read from the book's own tags (EPUB 3 belongs-to-collection + group-position, and calibre:series + series_index) and grouped in the Series tab in number order. Books already on the shelf are checked once; a series set by hand is never changed. 1.9.1: years read as words (every 4-digit number 1000-2099).

## Su's decisions
- Voice: Kokoro "Hannah", full quality. Su did not want any of the Piper voices.
- "1x" speed is a little slower than normal (Su's wish).
- Settings for a cooler tablet: Voice power (Gentle, Normal, Fast) and Prepare ahead (20 s, 1 min, 5 min).
- The graphics-chip voice option was removed because it ran hotter.
- Livelier voice search (2026-11-30): British Kokoro voices, Supertonic and Pocket TTS were tried. Su: Hannah is still the best. Samples in project files quillsong/british and quillsong/lively.

## Known bugs
- The tablet can get warm while reading aloud for a long time.

## To-do
- Su presses Publish in Studio to send 1.9.4 to the public App Vault.
- Su confirms (if not yet): wooden shelves; years read as words; the American Revolution books grouped as a series.
- Su tests the Gentle voice power setting.
