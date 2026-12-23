# meow.mp3 STUDIO — 0.4.0

Android music studio project built with Kotlin and Jetpack Compose.

## 0.4.0 — Editing foundation
- Select a saved vocal take
- Listen and seek through its timeline
- Choose a start and end range
- Export the selected range as a separate M4A file; the source take is preserved

## Build
Use JDK 17 and Android SDK 35. Open the repository in Android Studio or use the included GitHub Actions workflow to build a debug APK.

## Current limitations
This is an editing foundation, not yet a full multitrack DAW. It edits one AAC/M4A file at a time. Multiple simultaneous tracks, waveform rendering, split-at-cursor, undo/redo, effects, AI generation, mixing, mastering and WAV/MP3 export remain on the roadmap. AAC frame boundaries may make trim points approximate. Physical-device testing is required.

See `docs/ROADMAP.md` and `docs/QA_CHECKLIST.md`.
