# QA checklist — 0.4.0

## Build and regression
- [ ] GitHub Actions completes assembleDebug
- [ ] Install and launch on Android 7.0+
- [ ] Re-run all 0.3.0 recording, lyrics and take-management checks

## Editor
- [ ] Recording list loads and empty state is clear
- [ ] Selecting another take stops the previous player
- [ ] Playback starts, stops and completes without leaked MediaPlayer
- [ ] Seek slider follows playback and allows repositioning
- [ ] Duration metadata is handled when missing or unreadable
- [ ] Trim start and end cannot cross or create a zero-length range
- [ ] Trimming writes a separate M4A file; original remains unchanged
- [ ] Failed trim removes partial output and displays an error
- [ ] Repeated trims create distinct output names

## Known limitations
- The editor currently supports selecting, seeking and trimming one AAC/M4A audio file at a time.
- This is not yet a multitrack DAW: no multiple simultaneous tracks, mixing, waveform rendering, split-at-cursor or undo/redo.
- AAC frame boundaries may make the cut point approximate by a small amount.
- Trimming compatibility must be checked on physical devices and varied AAC encoders.
- Background recording, timed karaoke highlighting, effects, AI generation and WAV/MP3 export are not implemented.
- Android compilation and device testing must still be confirmed by CI and physical-device QA.
