package com.utlover65.grandvandroid

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs the Android-native cloudflared executable compiled from Cloudflare's upstream source. */
class Cloudflared(private val context: Context) {
    @Volatile private var process: Process? = null
    @Volatile private var tunnelUrl: String? = null
    @Volatile private var lastExitCode: Int? = null
    @Volatile private var outputThread: Thread? = null

    // Native libraries are extracted by PackageManager when extractNativeLibs/useLegacyPackaging is enabled.
    private val binary = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")

    fun installed(): Boolean = binary.isFile && binary.canExecute()
    fun url(): String? = tunnelUrl
    fun running(): Boolean = process?.isAlive == true
    fun lastExit(): Int? = lastExitCode

    /** The executable is compiled into the APK in CI; this performs the on-device ABI/exec smoke test. */
    suspend fun install(onLog: (String) -> Unit = {}): File = withContext(Dispatchers.IO) {
        check(installed()) {
            "This APK does not contain the Android ARM64 cloudflared binary. Build it with scripts/build-cloudflared-android.sh or the Android APK workflow."
        }
        val probe = ProcessBuilder(binary.absolutePath, "version")
            .redirectErrorStream(true)
            .apply { environment()["GODEBUG"] = "netdns=cgo" }
            .start()
        if (!probe.waitFor(20, TimeUnit.SECONDS)) {
            probe.destroyForcibly()
            error("Android cloudflared did not finish its version check")
        }
        val text = probe.inputStream.bufferedReader().use { it.readText() }.trim()
        check(probe.exitValue() == 0) { "cloudflared failed its Android runtime check: ${text.take(300)}" }
        onLog("Android cloudflared ready: ${text.lineSequence().firstOrNull().orEmpty()}")
        binary
    }

    /** Starts a temporary Cloudflare Quick Tunnel and waits until its HTTPS origin is emitted. */
    suspend fun start(port: Int, onLog: (String) -> Unit = {}, onExit: () -> Unit = {}): String = withContext(Dispatchers.IO) {
        require(port in 1024..65535) { "Invalid local host port" }
        install(onLog)
        stop()
        val child = ProcessBuilder(
            binary.absolutePath, "tunnel", "--no-autoupdate", "--protocol", "http2", "--url", "http://127.0.0.1:$port"
        ).redirectErrorStream(true).apply {
            // Android's resolver is exposed by bionic/netd. The Android-targeted build includes cgo.
            environment()["GODEBUG"] = "netdns=cgo"
        }.start()
        process = child
        tunnelUrl = null
        lastExitCode = null
        val ready = java.util.concurrent.CountDownLatch(1)
        val reader = Thread({
            try {
                child.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        onLog("Cloudflare: $line")
                        if (tunnelUrl == null) {
                            val match = Regex("https://[A-Za-z0-9-]+\\.trycloudflare\\.com").find(line)?.value
                            if (match != null) { tunnelUrl = match; ready.countDown() }
                        }
                    }
                }
            } catch (e: Exception) {
                onLog("Cloudflared output reader stopped: ${e.message}")
            } finally {
                val exitCode = runCatching { child.waitFor() }.getOrNull()
                lastExitCode = exitCode
                if (process === child) {
                    process = null
                    tunnelUrl = null
                    onLog("Cloudflared exited (code ${exitCode ?: "unknown"})")
                    runCatching { onExit() }
                }
                ready.countDown()
            }
        }, "GrandV-cloudflared-output").apply { isDaemon = true; start() }
        outputThread = reader

        val completed = ready.await(45, TimeUnit.SECONDS)
        val url = tunnelUrl
        if (!completed || url.isNullOrBlank()) {
            val alive = child.isAlive
            stop()
            error(if (alive) "Cloudflare did not return a Quick Tunnel URL within 45 seconds" else "cloudflared exited before returning a Quick Tunnel URL (code ${lastExitCode ?: "unknown"})")
        }
        onLog("Cloudflare Quick Tunnel is ready: $url")
        url
    }

    @Synchronized fun stop() {
        val child = process
        process = null
        tunnelUrl = null
        if (child != null) {
            runCatching { child.destroy() }
            if (child.isAlive) runCatching { child.waitFor(1200, TimeUnit.MILLISECONDS) }
            if (child.isAlive) runCatching { child.destroyForcibly() }
            GrandVDiagnostics.record("Cloudflare", "Quick Tunnel stopped")
        }
        outputThread?.interrupt()
        outputThread = null
    }
}
