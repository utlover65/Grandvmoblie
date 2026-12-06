# GrandV Android — 0.5.1

A new native Android launcher and host for the browser-based Grand-V project. It adapts the behavior of the upstream Windows launcher to Android's document picker, foreground-service, certificate, and networking APIs.

**Application ID:** `com.utlover65.grandvandroid`  
**Minimum Android:** API 26  
**Compile SDK:** API 36  
**Target SDK:** API 35  
**Default host port:** `8787`

## What is implemented

### Game assets and launch
- Uses the GrandV-assets magnet URI from the upstream launcher, hands it to an installed Android torrent client, and provides a copy-magnet fallback.
- Uses Android's Storage Access Framework to select the downloaded directory and retains permission to read it.
- Verifies the `mirror/playgta5.com/launcher.html` entry point. When the upstream `grandv-assets.json` manifest is present, validates its format, safe relative paths, and every listed file size before hosting.
- Streams the selected document-tree files; it does not make a second full copy of the game package.
- Serves browser assets with byte ranges, MIME handling, and COOP/COEP/CORP headers needed by cross-origin-isolated browser features.
- Opens the actual local `launcher.html` game entry in the user's browser, with a combined **Start server & open game** action.

### Hosting and sharing
- Device-only, LAN, and external/public hosting modes.
- Foreground special-use service for user-started hosting, with a notification Stop action and restart recovery using the persisted SAF folder grant/settings (subject to Android stopping or revoking the service/permission).
- CPU wake lock while hosting; Wi-Fi performance lock for LAN/public hosting. These improve uptime while the screen is off but use more battery. Locks release when the server stops.
- LAN UDP discovery using the upstream `GTA5LAN1` marker and port `8014`.
- Per-source-IP distinct-client caps, concurrent HTTP/WebSocket request/session caps, and per-IP bandwidth throttling.
- Multiplayer WebSocket relay using protocol version 1, two players per room, access-code checks, room/build/map checks, 20 Hz pose forwarding, message-rate limits, and pose validation.
- QR code, copy/share invitation, access-code and LAN certificate-fingerprint sharing.

### TLS and public access
- LAN HTTPS with an app-generated private CA, per-host certificate, SANs for localhost and current local IPv4 addresses, certificate download, SHA-256 fingerprint verification, Android certificate installer, and certificate sharing.
- Direct public HTTPS using an imported PKCS#12/PFX key store. Password is encrypted with an Android Keystore AES-GCM key. Certificate validity and hostname SAN are checked before the server binds.
- Reverse-proxy mode using an externally configured HTTPS origin. The app's external HTTP listener remains loopback-only in this mode, so the reverse proxy must be co-located on the Android device; for a separate public host, use the built-in Quick Tunnel or direct HTTPS mode instead.
- Cloudflare Quick Tunnel support: the Android CI workflow builds Cloudflare's upstream `cloudflared` source for Android ARM64 with the Android NDK; the app performs an on-device executable smoke test and starts a temporary HTTPS tunnel over HTTP/2 using Android's native DNS resolver.
- Tunnel exit resets the shared public link without stopping the local host.
- Browser compatibility check page, opened in the same external browser used for gameplay, reports WebGPU, BC texture compression, WebAssembly, cross-origin isolation, and SharedArrayBuffer availability.

### Game persistence and diagnostics
- `/userdata` save restore, put and delete routes with profile/path validation, traversal protection, per-profile locking, tombstones, and upstream 32 MiB/file and 64 MiB/profile limits.
- `/data/batch` range batching with 64 MiB aggregate limit, gzip support, and `X-Run-Lengths`.
- `/log` intake and rotating 4 MiB diagnostic log.
- Device-only runtime port changes through the local launcher capability, with a replacement loopback listener and graceful old-listener drain.
- Android troubleshooting guide and optional upstream donation-address copy panel.
- Live-follow console with copy and clear controls.
- Troubleshooting and project links.

## Download and run

1. Install an Android torrent client that can handle `magnet:` links.
2. Install the APK, tap **Get GrandV-assets (torrent)**, and complete the download in that torrent client.
3. Return to GrandV Android, tap **Select downloaded GrandV-assets folder**, and select the directory that directly contains `mirror/`.
4. For play on this tablet only, leave the audience set to **This device only** and tap **Start server**.
5. Tap **Check this browser for GrandV features** in the same browser you intend to use, review the diagnostic results, then tap **Open game in browser**. Use a current Chromium-based browser; the app deliberately opens an external browser rather than a WebView.

For other devices on the same network, set the audience to **LAN / local network**, restart the server, find the host on the other device, and install/verify the host's root certificate before opening the HTTPS game link. The certificate fingerprint should be confirmed with the host over a trusted channel.

## Public hosting choices

- **Quick Tunnel:** set audience to Public, enable Quick Tunnel, start the server, and use **Start Cloudflare Quick Tunnel**. This creates a temporary public URL. It is intended for testing, not permanent hosting.
- **HTTPS reverse proxy:** set audience to Public, enter the HTTPS origin, leave direct HTTPS disabled, and configure a trusted proxy to forward the app's port and `/relay` WebSocket endpoint while preserving COOP/COEP headers.
- **Direct HTTPS:** import a `.p12`/`.pfx` certificate, enable direct HTTPS, enter the HTTPS origin matching the certificate SAN, then forward the chosen port from the router/firewall to the Android device. The PKCS#12 file must include the private key and server certificate chain; the same password is used for the store and private-key entry.

To convert PEM files to PKCS#12 outside the app, use an OpenSSL installation:

```sh
openssl pkcs12 -export -in fullchain.pem -inkey privkey.pem -out grandv-host.p12 -name grandv
```

Do not expose a public server without a trusted HTTPS endpoint and a strong multiplayer access code. Public hosting uses the Android device's network/upload capacity.

## Build

Requires JDK 21, Go (the version declared by the current cloudflared checkout), Gradle 8.13, Android SDK platform 36, Android build-tools 36.0.0, and Android NDK 27.2.12479018. The APK workflow checks out Cloudflare's current release and cross-compiles its Android ARM64 executable before building the app. For a local build, install the listed Android NDK, fetch the Cloudflare source at its latest release tag, compile the Android executable, then run the Gradle build:

```sh
bash scripts/fetch-cloudflared-source.sh
bash scripts/build-cloudflared-android.sh
gradle testDebugUnitTest lintDebug assembleDebug
```

APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The repository includes `.github/workflows/android.yml`. Push this project to a GitHub repository and the **Android APK** Actions workflow will build the Android-native cloudflared executable, run unit tests and lint, build the debug APK, and publish it as the `GrandV-Android-debug` workflow artifact. See `THIRD_PARTY_NOTICES.md` for bundled component licensing.

## Compatibility and parity limits

This is a substantial Android port of the launcher/backend, but it is **not verified 1:1 parity** and it is not a native GTA V engine port. Grand-V's game is browser-loaded; this app hosts the actual downloaded asset files and opens the browser game entry point.

- The torrent is handed to an installed Android torrent client. The app does not implement its own BitTorrent engine.
- The Android browser/device must support the exact game build's WebGPU/WebAssembly features, shared-memory workers, and compressed texture formats. Upstream mobile support is experimental. The browser check is diagnostic only; a successful APK build, compatibility report, or HTTP response does not prove that gameplay works.
- The Quick Tunnel executable is cross-compiled for Android ARM64 in the CI workflow. It requires an ARM64 device and working outbound Cloudflare connectivity; a successful version check does not guarantee a tunnel URL can be allocated.
- The Android port uses PKCS#12 import for direct HTTPS, rather than the desktop launcher's separate PEM certificate/key file pickers.
- Runtime port changes are supported only for device-only hosting through the guarded `/__local/port` endpoint. Change the port in Advanced settings and restart for LAN/public modes.
- Public reverse-proxy mode is for a reverse proxy running on the same Android device. A remote proxy cannot directly reach the loopback-only listener; use Quick Tunnel or direct HTTPS for a separate public host.
- LAN discovery depends on local Wi-Fi broadcast behavior and can be blocked by guest networks, AP isolation, VPNs, or router settings.
- The relay is experimental and retains the upstream two-peer-per-room model.
- The donation display is adapted to Android copy controls rather than reproducing the desktop QR/modal layout. Desktop Windows/macOS/Linux GUI-only features are not included.

## Security and data handling

- Game files are read using the Android document-tree permission selected by the user. The app does not upload the game package as part of local hosting.
- Game save data and TLS material are stored in app-private storage. Imported PKCS#12 passwords are encrypted with Android Keystore.
- LAN mode serves a private certificate authority. Only install a certificate after verifying its SHA-256 fingerprint.
- Public hosting should use a trusted HTTPS origin. Do not install an unknown host certificate or share an access code publicly.
- No GrandV game assets are bundled in this source project.
