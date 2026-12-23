# Harry Potter quiz: NOTES

**Purpose:** a quiz on every Harry Potter book and movie, with 5 levels and 5 questions per quiz.

**Files:** pages in `apps/potterquiz/web/`, icon in `apps/potterquiz/icon.png`, APK shell in `android/potterquiz/` (id `potterquiz`, package `com.glickshulem.potterquiz`).
The master copy is in the files of Shulem's Claude project "quiz" (`app/`, `questions/`); `app/android/build.py` there turns it into these pages. Make changes there first, then copy them here.

**Rules:**
- Original artwork only: no movie photos, actors or logos, also in the listing and screenshots.
- Never change question ids or the package name, or saved scores are lost.
- The version is in two places that must match: `android/potterquiz/app/build.gradle` and `VERSION` in `web/catalog.js`.
- Results and question reports are kept on the device only. The app works without internet.
