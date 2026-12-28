# AnyNetFTP v2.0 (Android / Kotlin)

An all-in-one offline file-sharing Android app that works over **Wi-Fi**, **Hotspot**, or **USB Tethering** — without requiring Wi-Fi to be turned on — complete with a **Universal Package Installer** (`.apk`, `.apks`, `.xapk`, `.apkm`, `.zip`), **Quick Share** integration, **Folder Sharing**, a built-in **FTP + Web UI server**, and full **English & Arabic** UI support.

## Download
- **Latest APK (v2.0.0):** [AnyNetFTP-v2.0.0-debug.apk](https://github.com/hatmshor/AnyNetFTP/raw/main/releases/AnyNetFTP-v2.0.0-debug.apk)
- **Releases:** [AnyNetFTP Releases](https://github.com/hatmshor/AnyNetFTP/releases/tag/v2.0.0)

## Features

### 1. Network-Agnostic Transfer (No Wi-Fi Required)
- Binds directly to `0.0.0.0` without checking `WifiManager.isWifiEnabled`.
- Automatically detects and lists active IPv4 addresses for:
  - **Hotspot / SoftAP** (`ap*`, `swlan*`, `wlan1`, `192.168.43.*`)
  - **USB Tethering / RNDIS** (`rndis*`, `usb*`, `ncm*`, `192.168.42.*`)
  - **Wi-Fi** (`wlan0`)
  - **Ethernet**, **Bluetooth PAN**, and **VPN**
- Refreshes automatically when interfaces connect or disconnect while the server is running.

### 2. Quick Share Tab (Mi Share-Style Picker)
- Multi-select **Apps & Games** (with icons, search bar, version, size, and system-app toggle), **Photos**, **Videos**, **Audio**, **Files**, and **entire Folders**.
- **Automatic Split APK Bundling:** Installed apps using Play Store App Bundles (`splitSourceDirs`) are automatically packed into a complete, installable `.apks` bundle (`base.apk` + splits + `meta.json`) using fast `STORED` archiving.
- **Full Folder Sharing:** Pick any folder via `OpenDocumentTree`; it is counted and packed recursively into `<FolderName>.zip` preserving subfolders and UTF-8 filenames.
- **Share AnyNetFTP:** One-tap button to share the app's own APK from the top bar, Share tab, or directly from the receiver's browser page.

### 3. Transfer Modes (Wi-Fi / Hotspot QR / USB / Quick Share)
- **Same Wi-Fi / LAN:** Automatic sender discovery via UDP broadcast (`45678`) so nearby devices running AnyNetFTP can receive in one tap.
- **Hotspot (2-Step QR):** Starts a rootless `LocalOnlyHotspot` (Android 8+) and displays:
  1. **Step 1 — Wi-Fi QR (`WIFI:T:WPA;...`):** Scan to join the Hotspot without typing the password.
  2. **Step 2 — Share QR (`http://...`):** Works even if the receiver does **not** have AnyNetFTP — scan with a standard camera to download selected items in the browser, download the AnyNetFTP APK, or copy the FTP link.
- **USB Tethering / Active Network:** Fast, reliable cable transfers using active interface discovery.
- **Quick Share Integration:**
  - Direct **Quick Share** send button (targets Google/Samsung Quick Share if installed, with system Share Sheet fallback).
  - Handles incoming `ACTION_SEND` / `ACTION_SEND_MULTIPLE` intents (installable packages open straight in the Universal Installer; other files load into the Share Queue).
  - Automatically scans `Downloads/Quick Share` and `Downloads/Nearby Share` inside the Receive and Install screens.
- **Offline QR Scanner:** Built with CameraX + ZXing (zero ML Kit dependency) to scan both Wi-Fi QR codes and share links.

### 4. Universal Package Installer
- Installs **`.apk`**, **`.apks`**, **`.xapk`**, **`.apkm`**, and **`.zip`** bundles atomically using Android's `PackageInstaller.Session` API.
- **Smart ABI Filtering:** Automatically selects splits matching the device's `Build.SUPPORTED_ABIS` (`arm64-v8a`, `armeabi-v7a`, `x86_64`) to prevent `INSTALL_FAILED_NO_MATCHING_ABIS`.
- **OBB Extraction (Best-Effort):** Extracts `.obb` files inside XAPK archives when storage permissions allow, with clear notices on Android 11+ scoped-storage restrictions.
- **Clear Error Diagnostics:** Explains signature conflicts, version downgrades, missing splits, ABI mismatches, insufficient storage, and Play Protect blocks.
- *Note: Apps protected by Google PairIP / Play Integrity DRM may still require launching/installing from Google Play.*

### 5. Full FTP Server + Offline Web UI
- Pure Kotlin RFC-959 + RFC-2428 (`EPSV`) + RFC-3659 (`MLSD`/`MLST`/`SIZE`/`MDTM`) + UTF-8 (`OPTS UTF8 ON`) FTP server.
- Replies to `PASV` using the exact local IP of the client's control socket so transfers work reliably when multiple networks are active.
- Offline responsive browser UI with drag-and-drop multi-file upload, progress bar, folder creation, rename, delete, download, and inline preview with HTTP `Range` support.
- Configurable ports (default FTP `2121`, HTTP `8080`), anonymous or authenticated login (HTTP Basic Auth supported), read-only mode, `WakeLock` foreground service, and `PathSafety` traversal protection.

### 6. Bilingual UI (English & Arabic)
- Automatically follows the device locale with an instant in-app **EN / عربي** toggle.

## Building & Testing
```bash
gradle testDebugUnitTest assembleDebug
```
The debug APK is generated at:
`app/build/outputs/apk/debug/app-debug.apk`
