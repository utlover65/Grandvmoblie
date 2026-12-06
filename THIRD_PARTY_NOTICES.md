# Third-party notices

This Android port uses the following third-party software:

- **Cloudflare cloudflared** — Apache License 2.0. The Android APK workflow checks out the current tagged source from `https://github.com/cloudflare/cloudflared`, compiles it for Android ARM64, and copies its upstream `LICENSE` into the APK at `assets/licenses/cloudflared-APACHE-2.0.txt`.
- **Ktor** — Apache License 2.0. Source: https://github.com/ktorio/ktor
- **Bouncy Castle** — MIT-style license. Source: https://www.bouncycastle.org/licence.html
- **ZXing** — Apache License 2.0. Source: https://github.com/zxing/zxing
- **AndroidX DocumentFile / Core** — Apache License 2.0. Source: https://developer.android.com/jetpack/androidx
- **Kotlin / kotlinx.coroutines** — Apache License 2.0. Source: https://github.com/JetBrains/kotlin

The full upstream cloudflared license is carried into CI-built APKs. Refer to each upstream project for its current copyright and license notices.
