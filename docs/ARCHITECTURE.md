# Architecture notes

The current app is a deliberately small Android-first foundation. UI is built with Kotlin and Jetpack Compose; Android MediaRecorder captures microphone audio; MediaPlayer previews saved takes; SharedPreferences stores the current song draft; audio files live in the app-private files directory.

Before adding a full editor, split the app into clear layers:

- `core/ui`: theme, reusable controls, typography and icons.
- `core/audio`: recorder/player interfaces and Android implementations.
- `data/projects`: project metadata, persistence and migrations.
- `feature/home`: dashboard and project creation.
- `feature/recording`: takes, lyrics and recording workflow.
- `feature/editor`: non-destructive timeline and editing commands.
- `feature/ai`: backend client and generation jobs.

Keep raw recordings immutable. Editing and effects should produce derived assets so users can always return to the original take. AI credentials belong on a backend, never in the Android APK. Long-running audio and generation jobs need explicit progress, cancellation and error handling.
