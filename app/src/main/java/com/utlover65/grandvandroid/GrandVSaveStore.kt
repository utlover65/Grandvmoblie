package com.utlover65.grandvandroid

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Sandboxed Android implementation of the upstream /userdata profile API. */
class GrandVSaveStore(private val context: Context) {
    companion object {
        const val MAX_FILE = 32 * 1024 * 1024
        const val MAX_PROFILE = 64 * 1024 * 1024
        // A single bounded lock avoids unbounded lock-map growth from arbitrary profile IDs.
        private val saveLock = Any()
    }

    fun put(profile: String, encodedPath: String, data: ByteArray, mtime: Double?) = synchronized(saveLock) {
        require(profileId(profile)) { "Invalid profile ID" }
        require(data.size <= MAX_FILE) { "Save exceeds 32 MiB" }
        val relative = decodePath(encodedPath)
        val root = profileRoot(profile)
        val target = safe(root, relative)
        var total = data.size.toLong()
        root.walkTopDown().filter { it.isFile && it != target && it.name != ".tombstones.json" }.forEach { total = Math.addExact(total, it.length()) }
        require(total <= MAX_PROFILE) { "Profile exceeds 64 MiB" }
        val tombstones = readTombstones(root)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.outputStream().use { it.write(data); it.fd.sync() }
        if (!temp.renameTo(target)) { temp.copyTo(target, overwrite = true); temp.delete() }
        if (mtime != null && mtime.isFinite() && mtime > 0.0 && mtime < 4102444800000.0) target.setLastModified(mtime.toLong())
        tombstones.remove(relative)
        writeTombstones(root, tombstones)
    }

    fun delete(profile: String, encodedPath: String) = synchronized(saveLock) {
        require(profileId(profile)) { "Invalid profile ID" }
        val relative = decodePath(encodedPath)
        val root = profileRoot(profile)
        val target = safe(root, relative)
        val tombstones = readTombstones(root)
        tombstones.put(relative, System.currentTimeMillis())
        writeTombstones(root, tombstones)
        if (target.exists() && target.isFile) target.delete()
    }

    fun restore(profile: String): JSONObject = synchronized(saveLock) {
        require(profileId(profile)) { "Invalid profile ID" }
        val root = profileRoot(profile)
        val deleted = readTombstones(root)
        val files = JSONArray(); var total = 0L
        root.walkTopDown().filter { it.isFile && it.name != ".tombstones.json" }.forEach { file ->
            val relative = file.relativeTo(root).invariantSeparatorsPath
            if (deleted.has(relative) || !validRelative(relative)) return@forEach
            require(file.length() <= MAX_FILE) { "Profile file exceeds 32 MiB" }
            total = Math.addExact(total, file.length()); require(total <= MAX_PROFILE) { "Profile exceeds 64 MiB" }
            files.put(JSONObject().put("path", "/userdata/$relative")
                .put("data", Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
                .put("mtime", file.lastModified()))
        }
        val tombstones = JSONArray()
        deleted.keys().asSequence().forEach { key ->
            if (validRelative(key)) tombstones.put(JSONObject().put("path", "/userdata/$key").put("mtime", deleted.optLong(key, 0)))
        }
        JSONObject().put("files", files).put("tombstones", tombstones)
    }

    fun profileBytes(profile: String): Long = synchronized(saveLock) {
        profileRoot(profile).walkTopDown().filter { it.isFile }.fold(0L) { total, file -> Math.addExact(total, file.length()) }
    }

    private fun profileRoot(profile: String): File = File(File(context.filesDir, "userdata"), profile).apply { mkdirs() }.canonicalFile
    private fun safe(root: File, relative: String): File {
        require(validRelative(relative)) { "Invalid userdata path" }
        val target = File(root, relative).canonicalFile
        require(target.path.startsWith(root.path + File.separator)) { "Path escapes profile" }
        return target
    }
    private fun decodePath(encoded: String): String {
        require(encoded.isNotBlank() && encoded.length <= 2048) { "Invalid userdata URL" }
        val normalized = encoded.trimEnd('=')
        val decoded = String(Base64.decode(normalized, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
        require(decoded.startsWith("/userdata/")) { "Invalid userdata path" }
        val relative = decoded.removePrefix("/userdata/")
        require(validRelative(relative)) { "Invalid userdata path" }
        return relative
    }
    private fun validRelative(path: String): Boolean {
        if (path.isBlank() || path.length > 1024 || '\\' in path || '\u0000' in path || ':' in path) return false
        return path.split('/').all { part ->
            if (part.isBlank() || part == "." || part == ".." || part.endsWith(' ') || part.endsWith('.') || part == ".tombstones.json" || part.any { it.code < 32 }) return@all false
            val base = part.substringBefore('.').uppercase(Locale.ROOT)
            base !in setOf("CON", "PRN", "AUX", "NUL") && !(base.length == 4 && (base.startsWith("COM") || base.startsWith("LPT")) && base[3] in '1'..'9')
        }
    }
    private fun profileId(id: String) = id.length == 32 && id.all { it in '0'..'9' || it in 'a'..'f' }
    private fun readTombstones(root: File): JSONObject {
        val file = File(root, ".tombstones.json")
        if (!file.exists()) return JSONObject()
        val raw = org.json.JSONTokener(file.readText(Charsets.UTF_8)).nextValue()
        if (raw is JSONObject) {
            val validated = JSONObject()
            val keys = raw.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                require(validRelative(key)) { "Invalid tombstone path" }
                val value = raw.opt(key)
                require(value is Number) { "Invalid tombstone time" }
                val timestamp = value.toDouble()
                require(timestamp.isFinite() && timestamp >= 0.0 && timestamp <= Long.MAX_VALUE.toDouble()) {
                    "Invalid tombstone time"
                }
                validated.put(key, timestamp.toLong())
            }
            return validated
        }
        if (raw is JSONArray) {
            val migrated = JSONObject()
            for (i in 0 until raw.length()) {
                val value = raw.opt(i)
                if (value is String && validRelative(value)) migrated.put(value, 0L)
            }
            return migrated
        }
        error("Invalid tombstones file")
    }
    private fun writeTombstones(root: File, tombstones: JSONObject) {
        val file = File(root, ".tombstones.json")
        val temp = File(root, ".tombstones.tmp")
        temp.writeText(tombstones.toString(), Charsets.UTF_8)
        if (!temp.renameTo(file)) { temp.copyTo(file, overwrite = true); temp.delete() }
    }
}
