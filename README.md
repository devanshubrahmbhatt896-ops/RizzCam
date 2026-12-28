# RizzCam

**Minimalist Android vintage film, CCD digicam, instant, and retro video camera app — with the TwinFrame dual-aspect (`4:3 → 16:9 + 9:16`) engine built in as an integrated module.**

![Release](https://img.shields.io/badge/release-v1.0.0--mvp-1C1C1E?style=flat-square&labelColor=121212)
![Platform](https://img.shields.io/badge/Android-8.0%2B%20%2F%20API%2026-1C1C1E?style=flat-square&labelColor=121212)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose-1C1C1E?style=flat-square&labelColor=121212)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-1C1C1E?style=flat-square&labelColor=121212)
![CameraX](https://img.shields.io/badge/CameraX-1.7.0-1C1C1E?style=flat-square&labelColor=121212)

---

## Download / Latest Release

Download the latest APK directly from GitHub Releases:

- **Latest Release:** [github.com/devanshubrahmbhatt896-ops/RizzCam/releases/latest](https://github.com/devanshubrahmbhatt896-ops/RizzCam/releases/latest)
- **File:** `RizzCam-v1.0.0-mvp.apk`

**Sideloading instructions:**
1. Download `RizzCam-v1.0.0-mvp.apk` on your Android device (Android 8.0 / API 26 or newer).
2. Open the APK from your Downloads or file manager.
3. If prompted, enable **Install unknown apps** for that app and confirm the installation.

---

## Cameras & Modes

| Category | Profile | Aspect | Media | Description |
| :--- | :--- | :---: | :---: | :--- |
| **35mm Film** | `RC 35` | `3:2` | Photo | Classic daily warm-neutral film with soft highlight roll-off and fine grain |
| **35mm Film** | `FXN Daily` | `3:2` | Photo | Crisp daylight / cafe tones with subtle cool-green shadows |
| **35mm Film** | `F-1600` | `4:3` | Photo | High-ISO night film with lifted blacks, organic grain, and warm halation |
| **Digital CCD** | `CCD 02` | `4:3` | Photo | Y2K compact digicam look with punchy contrast and cool shadows |
| **Instant** | `Pola-S` | `1:1` | Photo | Warm faded instant film framed inside a classic white Polaroid-style border |
| **Retro Video** | `8mm Film` | `4:3` | Video | Media3 `GlEffect` shader with warm grade, grain, vignette, and gentle flicker (HEVC/H.264 + AAC) |
| **Retro Video** | `VHS / DCR` | `4:3` | Video | Media3 `GlEffect` shader with RGB chromatic shift, CRT scanlines, and video noise (HEVC/H.264 + AAC) |
| **Modes** | `TwinFrame Dual` | `4:3` | Both | Exports `16:9` and `9:16` together, or one of them from a movable glass window with subject tracking |

---

## Key Features

- **Shared Native OpenGL ES 2.0 / GLSL Pipeline:** Real-time viewfinder preview (`FilmGLSurfaceView`) and full-resolution offscreen JPEG processing (`4096×3072`, `ARGB_8888`, 98% JPEG quality via `FilmImageProcessor`) with zero external shader dependencies.
- **Analog Overlays:** Toggleable amber quartz LED date stamps, procedural edge light leaks (`PorterDuff.Mode.SCREEN`), and classic matte instant photo borders (`AnalogOverlayRenderer`).
- **Creative Shooting Tools:** Forced Flash (`Off / Auto / On` with front-camera warm-white screen flash), Self-Timer (`3s / 10s`), Double Exposure with live ~35% ghost overlay, Warmth slider (`-0.12` to `+0.12`), Soft Glow / Mist, and **Save Original** toggle.
- **Non-Destructive Gallery Import:** Edit any existing photo using Android's system Photo Picker (`ActivityResultContracts.PickVisualMedia`) — no broad storage permissions required.
- **In-App Film Roll Gallery:** Browse RizzCam's own `Pictures/RizzCam` and `Movies/RizzCam` captures with `All | Photos | Videos` filters, swipeable full-screen viewer, video playback, share, and delete confirmation.
- **TwinFrame Dual-Aspect Engine:** Integrated CameraX + Media3 Transformer module that records a single `4:3` master and exports both `16:9` and `9:16` MP4s (preferring hardware HEVC/H.265 with H.264 fallback).
- **Glass Window Reframing:** Choose `16:9` or `9:16` alone and a refractive glass window marks what is saved. Slide it at any time, including while recording; the video keeps running and the crop moves with your finger.
- **Subject Tracking:** Tap **Track** and then a person or object (or long-press it) and the window follows. If the subject disappears the window waits and picks it up again when it returns. Runs entirely on the device, and can be switched off in the capture settings.
- **Device-Limit Recording:** Offers every resolution and frame rate the active lens and encoder report, up to 8K and 240 fps, with one-tap *Sharpest* and *Fastest* shortcuts. Modes that a lens only provides in `16:9` use a `16:9` master.

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material 3
- **Camera:** AndroidX CameraX `1.7.0` (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-video`, `camera-view`)
- **Video Processing:** AndroidX Media3 `1.11.2` (`media3-transformer`, `media3-effect`, `media3-common`)
- **Graphics:** Native OpenGL ES 2.0 / EGL14 / GLSL
- **SDK:** `minSdk = 26`, `compileSdk = 36`, `targetSdk = 36`

---

## Output Paths & Build

- **Tested Device:** Motorola Edge 50 Fusion (`ZA222M5QVL`, Android 16)
- **Internal Package ID:** `com.twinframe.dualcam`
- **Photos:** `Pictures/RizzCam`
- **Videos:** `Movies/RizzCam`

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
├── core/
│   ├── camera/
│   │   ├── CameraManager.kt
│   │   ├── CaptureResampler.kt
│   │   └── FilmCameraController.kt
│   ├── media/
│   │   ├── CaptureFiles.kt
│   │   ├── FilmRollRepository.kt
│   │   └── RetroVideoExporter.kt
│   ├── model/
│   │   ├── CameraProfile.kt
│   │   └── CameraProfiles.kt
│   ├── reframe/
│   │   ├── FrameGeometry.kt
│   │   ├── ReframePath.kt
│   │   └── WindowFollower.kt
│   ├── render/
│   │   ├── AnalogOverlayRenderer.kt
│   │   ├── FilmGLSurfaceView.kt
│   │   ├── FilmImageProcessor.kt
│   │   ├── FilmShaderParams.kt
│   │   ├── FilmShaders.kt
│   │   ├── GalleryFilmEditor.kt
│   │   ├── GlassPreviewView.kt
│   │   ├── GlassShaders.kt
│   │   └── RetroVideoGlEffect.kt
│   ├── track/
│   │   ├── CorrelationTracker.kt
│   │   ├── Fft2d.kt
│   │   └── SubjectTracker.kt
│   └── ui/
│       ├── CameraSwitcherSheet.kt
│       ├── FilmCameraScreen.kt
│       ├── FilmRollGalleryScreen.kt
│       ├── FilmToolsSheet.kt
│       ├── GalleryImportScreen.kt
│       ├── PermissionGateScreen.kt
│       └── RizzCamHost.kt
├── modules/
│   └── twinframe/
│       ├── CameraScreen.kt
│       ├── DualCropOverlay.kt
│       ├── ExportSheet.kt
│       ├── ReframeController.kt
│       ├── ReframeControls.kt
│       └── media/
│           ├── DualVideoExporter.kt
│           └── ReframeEffect.kt
└── ui/
    └── theme/
        ├── Color.kt
        ├── Theme.kt
        └── Type.kt
```
