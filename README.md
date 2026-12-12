# SC Video Player (Android 7.0+ & Windows 7/8/10/11)

Dual-engine, MX Player-inspired video player built to fix broken `.webm` files (missing duration/Cues) and play virtually any video format smoothly.

## Features
- **Dual-Engine Android Architecture (Auto / HW / HW+ / SW):**
  - `HW`: AndroidX Media3 (ExoPlayer) + custom EBML `.webm` cluster scanner
  - `HW+`: `libmpv` (GPU / MediaCodec) with `hr-seek=yes` & exact ±10s seeking
  - `SW`: `libmpv` software decoding for legacy/rare codecs & styled `.ass`/`.ssa` subtitles
- **Full MX-Style Controls:**
  - Stackable double-tap right (+10s) / left (-10s) / center (play/pause)
  - Right vertical swipe: Volume (0–200% boost)
  - Left vertical swipe: Screen brightness
  - Horizontal swipe: Timeline scrub with live Δtime preview
  - Long-press: Temporary 2x playback speed while held
  - Pinch-to-zoom + Aspect ratio cycling (Fit / Crop / Stretch / 100%)
  - True Screen Lock (disables all touch/gestures until unlocked)
- **Subtitles & Audio:** Embedded track selection, external `.srt`/`.ass`/`.vtt` loader, subtitle delay sync (±ms), font size, vertical position, volume boost up to 200%.
- **Playback & Utilities:** Speed (0.25x–4.0x), Loop One / Repeat All / Shuffle, A-B Loop, Auto-Resume per video, Sleep Timer, Picture-in-Picture (PiP), Background Audio, Orientation Lock, Folder Browser, Frame Screenshot.

## Automatic Cloud Builds (GitHub Actions)
Push this repository to GitHub and open the **Actions** tab:
1. **Build SC Video Player (Android APK)** produces `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `universal` APKs.
2. **Build SC Video Player (Windows Portable)** produces a portable `SCVideoPlayer.exe` + `libmpv-2.dll` folder.
   - *Windows 7 / 8 Note:* Replace `libmpv-2.dll` in the extracted folder with a Win7-compatible `libmpv-2.dll` (e.g., 2023-11-03 `shinchiro`/`zhongfly` build); `SCVideoPlayer.exe` runs identically on Windows 7 SP1, 8, 10, and 11.
