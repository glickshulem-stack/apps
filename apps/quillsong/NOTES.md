# Quillsong — notes

## What it does
A book reader with lifelike page turns and two pages side by side on the tablet. Opens PDF, EPUB, Word and text files and reads them aloud in a natural offline voice, highlighting each word.

- This is Su's own app with its own signing key. Its source code is not in this repo (only the icon is here).
- New versions are added through App Vault Studio (+ Add app).

## Current version
1.9.1 (in Studio for testing): reads years the way people say them (1776 = seventeen seventy-six, 1960s = nineteen sixties). Every 4-digit number from 1000 to 2099 is read as a year (Su's choice).

## Su's decisions
- Voice: Kokoro "Hannah", full quality. Su did not want any of the Piper voices.
- "1x" speed is a little slower than normal (Su's wish).
- Settings for a cooler tablet: Voice power (Gentle, Normal, Fast) and Prepare ahead (20 s, 1 min, 5 min).
- The graphics-chip voice option was removed because it ran hotter.
- Livelier voice search (2026-11-30): British Kokoro voices, Supertonic and Pocket TTS were tried. Su: Hannah is still the best. Samples in project files quillsong/british and quillsong/lively.

## Known bugs
- The tablet can get warm while reading aloud for a long time.

## To-do
- Su tests 1.9.1: years read as words.
- Su tests the Gentle voice power setting.
