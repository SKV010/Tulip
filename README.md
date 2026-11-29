# Tulip (v1.0.0)

**Tulip** is an AR drawing & sketching suite consisting of a native **Android AR tracing app** (`tulip-android`) and a **Windows PC Studio** (`tulip-pc-studio`) for local Flux Neural Line Art generation over LAN.

> **Precompiled Binaries:** Compiled `v1.0.0` binaries (`Tulip-v1.0.0-release.apk` and `TulipStudio-Portable`) are distributed via **GitHub Releases** and are not committed to this repository.

---

## Features (v1.0.0)

### Tulip Android (`tulip-android/`)
- **Live Camera AR Overlay:** Trace reference images onto physical paper with pan, zoom, rotate, opacity, and lock/hide controls.
- **11 AGSL Real-Time Filters:** GPU-accelerated `RuntimeShader` pipeline for sketching, edge extraction, contrast, and tonal studies.
- **Breakdown Mode:** Deconstruct references into progressive drawing stages.
- **3-Type Infinite Grid:** Configurable perspective/proportion grids that scale and pan seamlessly.
- **Lightroom-Style `TulipSlider`:** Relative-drag precision slider for fine-tuning opacity and filter parameters without finger occlusion.
- **Strobe Mode:** Alternating reference/camera visibility for accurate proportion checking.
- **Video & Timelapse Recording:** Capture drawing sessions directly on-device with CameraX.
- **5 Synced Themes:** Cohesive dark UI themes synchronized across the app and PC Studio.
- **LAN Discovery & Sync:** Automatic UDP/HTTP discovery to receive generated line art directly from Tulip PC Studio.

### Tulip PC Studio (`tulip-pc-studio/`)
- **Local Flux Neural Line Art:** Tauri + Rust desktop companion that runs local diffusion/LLM inference (`sd-server` / `sd-cli` with CUDA or Vulkan) to convert photos into clean, traceable line art.
- **LAN Server & UDP Broadcast:** Serves generated line art and theme state directly to Tulip Android on the local network.

---

## Monorepo Structure

```text
Tulip/
├── tulip-android/       # Kotlin, Jetpack Compose, Material 3, CameraX, AGSL shaders (minSdk 33)
├── tulip-pc-studio/     # Tauri v2 (Rust backend + web frontend) for Windows
├── .gitignore
├── LICENSE
└── README.md
```

---

## Prerequisites & Building

### 1. Android App (`tulip-android/`)
- **JDK:** Java 17+
- **Android SDK:** `minSdk 33`, `compileSdk` / `targetSdk` per `app/build.gradle.kts`

Create `tulip-android/local.properties` pointing to your Android SDK:
```properties
sdk.dir=<ANDROID_SDK_PATH>
```

Build the debug or release APK using the Gradle wrapper:
```powershell
cd tulip-android
.\gradlew.bat testDebugUnitTest assembleDebug
```

### 2. Windows PC Studio (`tulip-pc-studio/`)
- **Rust toolchain** (with `x86_64-pc-windows-gnu` or MSVC target)
- **LLVM / MinGW** (`<LLVM_MINGW_PATH>`, if cross-compiling or using GNU target)
- **Node.js** (for `@tauri-apps/cli`)

```powershell
cd tulip-pc-studio
npm install
cargo build --manifest-path src-tauri/Cargo.toml --release
```

> **Note:** Local inference binaries (`bin/`, `bin_cuda/`) and GGUF/Safetensors weights (`models/`) are not included in source control. Place them alongside the built executable or set `TULIP_STUDIO_HOME` to your local studio directory.

---

## License

This project is licensed under the [MIT License](LICENSE).
