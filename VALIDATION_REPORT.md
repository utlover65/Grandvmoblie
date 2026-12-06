# GrandV Android 0.5.1 — validation report

## Checks completed in the available build environment

| Check | Result | Detail |
|---|---|---|
| Android XML parsing | PASS | `AndroidManifest.xml` and `res/xml/file_paths.xml` parsed successfully. |
| GitHub Actions YAML parsing | PASS | `.github/workflows/android.yml` parsed successfully. |
| Shell script syntax | PASS | Both Cloudflared source-fetch and Android build scripts passed `bash -n`. |
| Kotlin syntax scan | PASS | No Kotlin parser-category errors were emitted. Full symbol resolution could not complete because Android/Ktor/Gradle dependencies are not installed in this environment. |
| Asset range smoke tests | PASS | 8 cases passed: closed, open-ended, suffix, oversized suffix, out-of-range, inverted, multiple-range, and empty-file cases. |

## Not run — environment limitation

This environment does not have Gradle, the Android SDK/platform `android.jar`, or `adb`. Therefore it was not possible to run `testDebugUnitTest`, `lintDebug`, `assembleDebug`, install an APK, or test the app on a physical Android device. No APK is included and no Android build is claimed.

The project contains a GitHub Actions workflow that provisions JDK 21, Gradle 8.13, Android SDK 36, NDK 27.2.12479018, checks out Cloudflare's tagged `cloudflared` source, builds its ARM64 Android binary, runs tests/lint, assembles the debug APK, and uploads the APK artifact.

## Device / gameplay verification still required

- Install the CI-built APK on an ARM64 Android device.
- Complete the real GrandV-assets torrent download and verify the selected folder/manifest.
- Verify file streaming and game loading in the chosen external browser.
- Confirm actual playable gameplay, not merely a successful HTTP response or browser feature check.
- Test LAN discovery/certificate trust with a second device and multiplayer with two game clients.
- Test Cloudflare Quick Tunnel connectivity from the device's network.

Upstream mobile gameplay is experimental. The source port implements the launcher/backend functions but cannot guarantee that the current game build runs on a particular Android browser/GPU combination.
