# RizzCam

**Android vintage film, CCD digicam, and retro video camera app.**

RizzCam is a native Android camera app built with Kotlin and Jetpack Compose, designed for nostalgic film photography, CCD digicam aesthetics, and retro video capture. Its integrated **TwinFrame** dual-aspect module lets you shoot once in `4:3` and automatically output both **16:9 landscape** and **9:16 portrait** photos and videos.

---

## Key Features

- **TwinFrame Dual-Aspect Video (`4:3 → 16:9 + 9:16`):** Integrated CameraX + Media3 Transformer module that captures a single `4:3` master MP4 (preferring hardware HEVC/H.265 with H.264 fallback) and exports even-aligned `16:9` landscape and `9:16` portrait MP4s with high-bitrate CBR/VBR encoding.
- **TwinFrame Dual-Aspect Photo:** Captures a high-resolution `4:3` JPEG, preserves orientation via EXIF, and saves centered `16:9` and `9:16` JPEGs.
- **Dynamic Per-Lens Capability Probing:** Queries each lens's real hardware stream sizes, encoder limits, and supported frame-rate ranges (`30 fps` / `60 fps`) so controls only expose valid combinations.
- **Minimalist Dark UI & Live Crop Guides:** Neutral dark palette (`#121212` background, frosted glass overlays, `#F5F5F7` off-white controls) with a live `Both | 16:9 | 9:16` crop overlay over the 4:3 viewfinder.
- **Pro Viewfinder Controls:** Tap-to-Focus with animated focus ring, Pinch-to-Zoom with transient zoom badge, and a vertical Exposure Compensation (`EV`) rail with double-tap reset to `0.0 EV`.

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material 3
- **Camera:** AndroidX CameraX `1.7.0` (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-video`, `camera-view`)
- **Video Processing:** AndroidX Media3 `1.11.2` (`media3-transformer`, `media3-effect`, `media3-common`)
- **Concurrency & Lifecycle:** Kotlin Coroutines, Lifecycle Runtime Compose
- **SDK:** `minSdk = 26`, `compileSdk = 36`, `targetSdk = 36`

---

## Device Testing & Output Paths

- **Tested Device:** Motorola Edge 50 Fusion (`ZA222M5QVL`, Android 16)
- **Internal Package ID:** `com.twinframe.dualcam` (kept during rebrand for seamless in-place updates)
- **Videos:** Saved to `Movies/RizzCam` (`RizzCam_16x9_<timestamp>.mp4`, `RizzCam_9x16_<timestamp>.mp4`)
- **Photos:** Saved to `Pictures/RizzCam` (`RizzCam_16x9_<timestamp>.jpg`, `RizzCam_9x16_<timestamp>.jpg`)

---

## Build & Install

```powershell
# Build debug APK
.\gradlew.bat assembleDebug

# Install onto connected Android device
.\gradlew.bat installDebug

# Launch RizzCam
adb shell am start -n com.twinframe.dualcam/.MainActivity
```

---

## Project Structure

```text
app/src/main/java/com/twinframe/dualcam/
├── MainActivity.kt
├── camera/
│   └── CameraManager.kt
├── media/
│   └── DualVideoExporter.kt
└── ui/
    ├── CameraScreen.kt
    ├── DualCropOverlay.kt
    ├── ExportSheet.kt
    ├── PermissionGateScreen.kt
    └── theme/
        ├── Color.kt
        ├── Theme.kt
        └── Type.kt
```
