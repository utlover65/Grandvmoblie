# GrandV Android porting matrix — 0.5.1

| Desktop launcher/backend area | Android port status | Notes |
|---|---|---|
| Join by URL / open browser | Implemented | External browser intent; validates HTTP(S) origin. Includes Start & Open action. |
| Obtain game assets | Implemented as handoff | Reuses upstream magnet URI; Android torrent app performs the BitTorrent transfer; copy-magnet fallback included. |
| Folder selection / game entry validation | Implemented | SAF tree permission; expects `mirror/playgta5.com/launcher.html`. |
| Static game hosting | Implemented | Ktor CIO, streaming, range handling, MIME types, COOP/COEP/CORP. |
| Device-only / LAN / public audience | Implemented | Public proxy mode requires a co-located proxy; Quick Tunnel/direct HTTPS are separate options. |
| Max clients / max connections / bandwidth | Implemented with Android adaptation | Per-source-IP limits and byte throttling; the relay retains a hard 64-session ceiling. |
| LAN discovery | Implemented | `GTA5LAN1` UDP marker, port 8014, nonce validation, multicast lock. Router isolation/VPNs can block discovery. |
| LAN certificate setup | Implemented | App-generated CA + host cert, fingerprint display, verified download, Android certificate installer. Browser trust behavior varies by Android/browser version. |
| Direct HTTPS certificate import | Implemented with Android adaptation | PKCS#12/PFX rather than PEM/key pickers; password encrypted using Android Keystore. |
| Cloudflare Quick Tunnel | Implemented in CI source pipeline | CI cross-compiles Cloudflare's source for Android ARM64; runtime checks executable and tunnel. Must validate on device/network. |
| Multiplayer relay | Implemented protocol port | Protocol 1, two peers/room, check/join, access code, pose validation, 20 Hz, heartbeat, session caps. It remains experimental. |
| Save-data persistence | Implemented | `/userdata` profile restore/put/delete, bounded files/profiles, path validation, tombstones. |
| Batch assets / logging | Implemented | `/data/batch`, gzip, `X-Run-Lengths`; `/log` capped and rotated. |
| Local port mutation | Implemented | The device-only `/__local/port` capability can bind a replacement loopback listener, update the persisted setting and return the new URL before draining the old listener. |
| Browser diagnostics | Android addition | Checks WebGPU, BC compression, WebAssembly, cross-origin isolation, SharedArrayBuffer. It cannot certify WebAssembly memory64 or full game compatibility. |
| Troubleshooting / project links | Adapted | Android-specific troubleshooting guide and upstream project/community links. |
| Donation wallet UI | Adapted | Displays the four published upstream network/address pairs with copy controls; optional and not required for gameplay. |
| Desktop-only OS dialogs / GUI console | Replaced | Android UI, SAF, notification service, live log console. |

## Validation still required

- Run CI (`testDebugUnitTest`, `lintDebug`, `assembleDebug`) against this exact source snapshot.
- Install the resulting APK on an ARM64 Android device and test SAF access, foreground hosting, browser checks, and stop/restart behavior.
- Complete a full assets download and verify that all expected game files stream correctly.
- Test WebGPU + WebAssembly features and actually reach playable gameplay in the chosen browser.
- Test LAN discovery/certificate trust on a second physical device and relay play with two peers.
- Test Cloudflare Quick Tunnel on a real ARM64 Android build/network; cross-compiling the CLI and passing its version check does not prove Cloudflare edge connectivity.

This document intentionally distinguishes implemented source paths from device-verified behavior. No APK or gameplay test is claimed in this source-only delivery.

### Build toolchain

- Android Gradle Plugin 8.13.2, Kotlin Gradle Plugin 2.3.21, Gradle 8.13, JDK 21, Android SDK 36, and NDK 27.2.12479018 are pinned in the project/workflow.
