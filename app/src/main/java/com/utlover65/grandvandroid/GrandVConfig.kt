package com.utlover65.grandvandroid

import android.content.Context
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64

/** Persisted Android equivalents of the upstream launcher's Settings. */
data class GrandVSettings(
    var audience: String = "device",
    var port: Int = 8787,
    var maxClients: Int = 0,
    var maxConnections: Int = 0,
    var speedMiB: Double = 0.0,
    var multiplayer: Boolean = false,
    var accessCode: String = "",
    var publicOrigin: String = "",
    var quickTunnel: Boolean = false,
    var directHttps: Boolean = false,
    var encryptedTlsPassword: String = ""
) {
    fun validate(): String? {
        if (audience !in setOf("device", "lan", "external")) return "Invalid audience"
        if (port !in 1024..65535) return "Port must be between 1024 and 65535"
        if (port == 65535 && audience == "lan") return "LAN mode needs the next port for certificate setup"
        if (maxClients !in 0..10000) return "Max clients must be 0–10000"
        if (maxConnections !in 0..10000) return "Max connections must be 0–10000"
        if (!speedMiB.isFinite() || speedMiB < 0.0 || (speedMiB > 0.0 && speedMiB < 0.000001)) return "Invalid bandwidth"
        if (accessCode.isNotEmpty() && (accessCode.length !in 4..128 || accessCode.any { it.code !in 32..126 })) return "Invalid access code"
        if (quickTunnel && audience != "external") return "Quick Tunnel requires public hosting"
        if (directHttps && audience != "external") return "Direct HTTPS requires public hosting"
        if (directHttps && (quickTunnel || encryptedTlsPassword.isBlank())) return "Direct HTTPS needs an imported certificate"
        if (audience == "external" && !quickTunnel) {
            val u = runCatching { java.net.URI(publicOrigin) }.getOrNull()
            if (u == null || u.scheme != "https" || u.host.isNullOrBlank() ||
                (u.port != -1 && u.port !in 1..65535) ||
                u.rawPath !in listOf("", "/") || u.rawQuery != null ||
                u.rawFragment != null || u.userInfo != null) {
                return "Enter an HTTPS origin or enable Quick Tunnel"
            }
        }
        return null
    }

    fun json(): JSONObject = JSONObject().apply {
        put("audience", audience)
        put("port", port)
        put("maxClients", maxClients)
        put("maxConnections", maxConnections)
        put("speedMiB", speedMiB)
        put("multiplayer", multiplayer)
        put("accessCode", accessCode)
        put("publicOrigin", publicOrigin)
        put("quickTunnel", quickTunnel)
        put("directHttps", directHttps)
        put("encryptedTlsPassword", encryptedTlsPassword)
    }

    companion object {
        private const val PREFS = "grandv-settings"
        private const val KEY = "settings"

        fun load(context: Context): GrandVSettings {
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null) ?: return GrandVSettings()

            return runCatching {
                val j = JSONObject(raw)
                GrandVSettings(
                    audience = j.optString("audience", "device"),
                    port = j.optInt("port", 8787),
                    maxClients = j.optInt("maxClients", 0),
                    maxConnections = j.optInt("maxConnections", 0),
                    speedMiB = j.optDouble("speedMiB", 0.0),
                    multiplayer = j.optBoolean("multiplayer", false),
                    accessCode = j.optString("accessCode", ""),
                    publicOrigin = j.optString("publicOrigin", ""),
                    quickTunnel = j.optBoolean("quickTunnel", false),
                    directHttps = j.optBoolean("directHttps", false),
                    encryptedTlsPassword = j.optString("encryptedTlsPassword", "")
                )
            }.getOrElse { GrandVSettings() }
        }

        fun save(context: Context, settings: GrandVSettings) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, settings.json().toString())
                .apply()
        }

        fun randomCode(): String {
            val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}

object GrandVConfig {
    fun load(context: Context) = GrandVSettings.load(context)
    fun save(context: Context, settings: GrandVSettings) =
        GrandVSettings.save(context, settings)
    fun randomCode() = GrandVSettings.randomCode()
}
