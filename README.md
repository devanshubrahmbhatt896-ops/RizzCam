# TwinFrame

**Shoot once in 4:3, get both 16:9 landscape and 9:16 portrait simultaneously.**

TwinFrame is a native Android camera app built with Kotlin and Jetpack Compose. Instead of recording two separate takes or awkwardly cropping a 16:9 or 9:16 stream, TwinFrame captures a single high-resolution 4:3 master frame from the sensor and automatically produces both **16:9 landscape** and **9:16 portrait** outputs.

---

## Key Features

- **Simultaneous Dual-Aspect Video:** Captures a `4:3` master MP4 via CameraX and sequentially exports even-aligned `16:9` landscape and `9:16` portrait MP4s via AndroidX Media3 Transformer with high-bitrate CBR encoding (and automatic VBR fallback).
- **Simultaneous Dual-Aspect Photo:** Captures a high-resolution `4:3` JPEG, corrects EXIF orientation, and saves centered `16:9` and `9:16` JPEGs at 95% quality.
- **Dynamic Per-Lens Capability Probing:** Queries each lens's real hardware stream sizes, encoder limits, and supported frame-rate ranges (`30 fps` / `60 fps`) so the `Quality` & `FPS` popover only offers valid combinations.
- **Minimalist Dark UI & Live Crop Guides:** Apple iOS-inspired neutral dark palette (`#121212` background, frosted glass overlays, `#F5F5F7` off-white controls) with a live `Both | 16:9 | 9:16` crop overlay over the 4:3 viewfinder.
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

- **Tested Device:** Motorola Edge 50 Fusion (Android 16)
- **Videos:** Saved to `Movies/TwinFrame` (`TwinFrame_16x9_<timestamp>.mp4`, `TwinFrame_9x16_<timestamp>.mp4`)
- **Photos:** Saved to `Pictures/TwinFrame` (`TwinFrame_16x9_<timestamp>.jpg`, `TwinFrame_9x16_<timestamp>.jpg`)

---

## Build & Install

```powershell
# Build debug APK
.\gradlew.bat assembleDebug

# Install onto connected Android device
.\gradlew.bat installDebug

# Launch TwinFrame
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
