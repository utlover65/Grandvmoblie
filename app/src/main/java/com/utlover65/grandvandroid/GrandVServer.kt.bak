package com.utlover65.grandvandroid

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.application.ApplicationCall
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.cio.CIO
import io.ktor.server.request.receiveStream
import io.ktor.server.request.origin
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.delete
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.websocket.close
import io.ktor.websocket.CloseReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.time.Duration.Companion.seconds

class GrandVServer(
    private val context: Context,
    private val treeUri: Uri,
    private val settings: GrandVSettings
) {
    data class Started(
        val url: String,
        val shareUrl: String,
        val accessCode: String,
        val fingerprint: String,
        val certificate: ByteArray?,
        val audience: String
    )
    private lateinit var assets: AssetTree
    private var engine: ApplicationEngine? = null
    private var directTls: DirectTlsMaterial? = null
    private var helperEngine: ApplicationEngine? = null
    private var advertiser: LanDiscovery.Advertiser? = null
    private var tls: LanTls.Material? = null
    private val token = GrandVConfig.randomCode()
    private var code = settings.accessCode
    private var relay: GrandVRelay? = null
    @Volatile private var effectivePublicOrigin: String = if (settings.quickTunnel) "" else settings.publicOrigin
    private val activeRequests = AtomicInteger(0)
    private val clients = ConcurrentHashMap<String, Long>()
    private val clientsLock = Any()
    private val rateSchedule = ConcurrentHashMap<String, Long>()
    private val rateLock = Any()
    private val stopFlag = AtomicInteger(0)

    private data class DirectTlsMaterial(val keyStore: KeyStore, val alias: String, val password: String, val certificate: X509Certificate)

    suspend fun start(): Started = withContext(Dispatchers.IO) {
        try {
            assets = AssetTree(context, treeUri)
            require(assets.launcherExists()) { "Selected folder is missing mirror/playgta5.com/launcher.html" }
            settings.validate()?.let { error(it) }
            if (settings.directHttps) directTls = loadDirectTls()
            if (settings.multiplayer && code.isBlank()) {
                code = GrandVConfig.randomCode()
                settings.accessCode = code
            }
            val relayCap = if (settings.maxConnections == 0) 64 else minOf(64, settings.maxConnections)
            relay = if (settings.multiplayer) GrandVRelay(code, relayCap.coerceAtLeast(1)) else null
            if (settings.audience == "lan") tls = LanTls.generate(context)
            val bindHost = if (settings.audience == "lan" || directTls != null) "0.0.0.0" else "127.0.0.1"
            val module: Application.() -> Unit = { configureGameRoutes() }
            if (tls != null) {
                val material = tls!!
                engine = embeddedServer(CIO, configure = {
                    sslConnector(material.keyStore, "grandv-lan", { "grandv-android-keystore".toCharArray() }, { "grandv-android-keystore".toCharArray() }) {
                        host = bindHost; port = settings.port
                    }
                }, module = module).also { it.start(wait = false) }
                // Plain companion listener provides the CA download and redirects game requests to HTTPS.
                helperEngine = embeddedServer(CIO, host = bindHost, port = settings.port + 1) {
                    routing {
                        get("/__lan/certificate.cer") {
                            if (!isPrivateAddress(call.request.origin.remoteHost)) return@get call.respond(HttpStatusCode.Forbidden)
                            call.respondBytes(material.rootCertificate, ContentType.parse("application/pkix-cert"))
                        }
                        get("/__lan/certificate-info") {
                            if (!isPrivateAddress(call.request.origin.remoteHost)) return@get call.respond(HttpStatusCode.Forbidden)
                            call.respondText(JSONObject().put("url", "/__lan/certificate.cer").put("sha256", material.fingerprint).toString(), ContentType.Application.Json)
                        }
                        get("/{path...}") {
                            if (!isPrivateAddress(call.request.origin.remoteHost)) return@get call.respond(HttpStatusCode.Forbidden)
                            call.respondRedirect(URLBuilder("https://${call.request.origin.remoteHost}:${settings.port}/launcher.html").build(), false)
                        }
                    }
                }.also { it.start(wait = false) }
                advertiser = LanDiscovery.Advertiser(context, settings.port, true, material.fingerprint).also { it.start() }
            } else if (directTls != null) {
                val material = directTls!!
                engine = embeddedServer(CIO, configure = {
                    sslConnector(material.keyStore, material.alias, { material.password.toCharArray() }, { material.password.toCharArray() }) {
                        host = bindHost; port = settings.port
                    }
                }, module = module).also { it.start(wait = false) }
            } else {
                engine = embeddedServer(CIO, host = bindHost, port = settings.port, module = module).also { it.start(wait = false) }
            }
            val localUrl = when {
                settings.audience == "lan" -> "https://localhost:${settings.port}/launcher.html"
                settings.audience == "external" && effectivePublicOrigin.isNotBlank() -> effectivePublicOrigin.trimEnd('/') + "/launcher.html"
                else -> "http://localhost:${settings.port}/launcher.html#local-launch=$token"
            }
            val ip = LanDiscovery.localIpv4().firstOrNull() ?: "127.0.0.1"
            val share = when {
                settings.audience == "external" && effectivePublicOrigin.isNotBlank() -> effectivePublicOrigin.trimEnd('/') + "/launcher.html"
                settings.audience == "lan" -> "https://$ip:${settings.port}/launcher.html"
                else -> localUrl
            }
            GrandVDiagnostics.record("Server", "Listening on $bindHost:${settings.port}; audience=${settings.audience}; https=${tls != null || directTls != null}; multiplayer=${settings.multiplayer}")
            Started(localUrl, share, code, tls?.fingerprint ?: "", tls?.rootCertificate, settings.audience)
        } catch (failure: Throwable) {
            advertiser?.stop(); advertiser = null
            runCatching { helperEngine?.stop(250, 750, java.util.concurrent.TimeUnit.MILLISECONDS) }; helperEngine = null
            runCatching { engine?.stop(250, 750, java.util.concurrent.TimeUnit.MILLISECONDS) }; engine = null
            directTls = null
            tls = null
            relay = null
            GrandVDiagnostics.record("Server", "Startup rolled back: ${failure.message ?: failure.javaClass.simpleName}")
            throw failure
        }
    }

    private fun loadDirectTls(): DirectTlsMaterial {
        val password = GrandVSecrets.decrypt(settings.encryptedTlsPassword)
        val file = File(context.filesDir, "direct-https/server.p12")
        require(file.isFile && file.length() in 1..(16L * 1024 * 1024)) { "Imported PKCS#12 certificate is missing or invalid" }
        val store = KeyStore.getInstance("PKCS12")
        file.inputStream().use { store.load(it, password.toCharArray()) }
        val aliases = store.aliases()
        var chosen: String? = null
        var certificate: X509Certificate? = null
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            if (!store.isKeyEntry(alias)) continue
            val found = store.getCertificate(alias) as? X509Certificate ?: continue
            chosen = alias
            certificate = found
            break
        }
        val alias = chosen ?: error("PKCS#12 file has no private-key certificate entry")
        val cert = certificate ?: error("PKCS#12 certificate entry is missing")
        cert.checkValidity()
        require(cert.keyUsage == null || cert.keyUsage.getOrNull(0) == true || cert.keyUsage.getOrNull(2) == true) {
            "Certificate key usage does not allow TLS server authentication"
        }
        val host = java.net.URI(settings.publicOrigin).host ?: error("HTTPS public origin has no hostname")
        val names = cert.subjectAlternativeNames.orEmpty().mapNotNull { row ->
            if (row.size < 2) return@mapNotNull null
            when (row[0]) {
                2, 7 -> row[1]?.toString()
                else -> null
            }
        }
        val matches = names.any { name ->
            name.equals(host, true) || (name.startsWith("*.") && host.endsWith(name.substring(1), true) &&
                host.removeSuffix(name.substring(1)).isNotEmpty() && !host.removeSuffix(name.substring(1)).dropLast(1).contains('.'))
        }
        require(matches) { "Certificate subjectAltName does not match HTTPS hostname $host" }
        val extendedUsage = cert.extendedKeyUsage
        require(extendedUsage == null || "1.3.6.1.5.5.7.3.1" in extendedUsage || "2.5.29.37.0" in extendedUsage) {
            "Certificate extended key usage does not permit TLS server authentication"
        }
        return DirectTlsMaterial(store, alias, password, cert)
    }

    fun setPublicOrigin(origin: String) {
        val parsed = runCatching { java.net.URI(origin) }.getOrNull() ?: error("Invalid public origin")
        require(parsed.scheme == "https" && !parsed.host.isNullOrBlank() && parsed.rawPath in listOf("", "/") && parsed.rawQuery == null && parsed.rawFragment == null && parsed.userInfo == null) { "Quick Tunnel returned an invalid HTTPS origin" }
        effectivePublicOrigin = "https://${parsed.rawAuthority}"
        GrandVDiagnostics.record("Cloudflare", "Public origin set to $effectivePublicOrigin")
    }

    fun resetTunnelOrigin() {
        if (!settings.directHttps) effectivePublicOrigin = if (settings.quickTunnel) "" else settings.publicOrigin
    }

    fun localUrl(): String = when {
        settings.audience == "lan" -> "https://localhost:${settings.port}/launcher.html"
        else -> "http://localhost:${settings.port}/launcher.html#local-launch=$token"
    }

    fun gameUrl(): String = if (settings.audience == "external" && effectivePublicOrigin.isNotBlank()) {
        effectivePublicOrigin.trimEnd('/') + "/launcher.html"
    } else localUrl()

    fun shareUrl(): String = when {
        settings.audience == "external" && effectivePublicOrigin.isNotBlank() -> effectivePublicOrigin.trimEnd('/') + "/launcher.html"
        settings.audience == "lan" -> "https://${LanDiscovery.localIpv4().firstOrNull() ?: "127.0.0.1"}:${settings.port}/launcher.html"
        else -> localUrl()
    }

    fun port(): Int = settings.port

    fun stop() {
        if (stopFlag.getAndSet(1) != 0) return
        advertiser?.stop(); advertiser = null
        runCatching { helperEngine?.stop(500, 1500, java.util.concurrent.TimeUnit.MILLISECONDS) }; helperEngine = null
        runCatching { engine?.stop(500, 1500, java.util.concurrent.TimeUnit.MILLISECONDS) }; engine = null
        directTls = null
        GrandVDiagnostics.record("Server", "Stopped")
    }

    private fun Application.configureGameRoutes() {
        install(WebSockets) {
            pingPeriod = 20.seconds
            timeout = 40.seconds
            maxFrameSize = 2048L
            masking = false
        }
        intercept(io.ktor.server.application.ApplicationCallPipeline.Call) {
            call.response.headers.append("Cross-Origin-Opener-Policy", "same-origin")
            call.response.headers.append("Cross-Origin-Embedder-Policy", "require-corp")
            call.response.headers.append("Cross-Origin-Resource-Policy", "same-origin")
            call.response.headers.append("Accept-Ranges", "bytes")

            val peerIp = call.request.origin.remoteHost
            if (settings.audience == "lan" && !isPrivateAddress(peerIp)) {
                call.respond(HttpStatusCode.Forbidden, "LAN mode accepts private peers only")
                finish()
                return@intercept
            }
            if (!admitClient(peerIp)) {
                call.response.headers.append(HttpHeaders.RetryAfter, "120")
                call.respond(HttpStatusCode.ServiceUnavailable, "Maximum clients reached")
                finish()
                return@intercept
            }
            val limit = if (settings.quickTunnel && settings.audience == "external") 200 else settings.maxConnections
            val active = activeRequests.incrementAndGet()
            if (limit > 0 && active > limit) {
                activeRequests.decrementAndGet()
                call.response.headers.append(HttpHeaders.RetryAfter, "1")
                call.respond(HttpStatusCode.ServiceUnavailable, "Maximum concurrent requests/sessions reached")
                finish()
                return@intercept
            }
            try { proceed() } finally { activeRequests.decrementAndGet() }
        }
        routing {
            get("/__lan/certificate.cer") {
                if (!isPrivateAddress(call.request.origin.remoteHost)) return@get call.respond(HttpStatusCode.Forbidden)
                val cert = tls?.rootCertificate ?: return@get call.respond(HttpStatusCode.NotFound)
                call.response.headers.append(HttpHeaders.ContentDisposition, "attachment; filename=\"lan-root-ca.cer\"")
                call.respondBytes(cert, ContentType.parse("application/pkix-cert"))
            }
            get("/__lan/certificate-info") {
                if (!isPrivateAddress(call.request.origin.remoteHost)) return@get call.respond(HttpStatusCode.Forbidden)
                val material = tls ?: return@get call.respond(HttpStatusCode.NotFound)
                call.respondText(JSONObject().put("url", "/__lan/certificate.cer").put("sha256", material.fingerprint).toString(), ContentType.Application.Json)
            }
            get("/__grandv/device-check") {
                call.respondText(GrandVCompatibilityPage.html, ContentType.Text.Html)
            }
            post("/log") {
                val body = call.receiveStream().use { stream ->
                    withContext(Dispatchers.IO) { stream.readBytesBounded(256 * 1024) }
                }
                val text = body.toString(Charsets.UTF_8).replace('\u0000', ' ')
                GrandVDiagnostics.record("Game", text)
                call.respond(HttpStatusCode.NoContent)
            }
            post("/data/batch") { call.serveBatch() }
            get("/userdata/{profile}") {
                val profile = call.parameters["profile"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                try {
                    val restored = withContext(Dispatchers.IO) { GrandVSaveStore(context).restore(profile).toString() }
                    call.respondText(restored, ContentType.Application.Json)
                } catch (e: Exception) {
                    call.respondText(e.message ?: "Invalid profile", status = HttpStatusCode.BadRequest)
                }
            }
            put("/userdata/{profile}/{encoded}") { call.serveUserdataPut() }
            delete("/userdata/{profile}/{encoded}") { call.serveUserdataDelete() }
            post("/__local/port") {
                if (settings.audience != "device" || call.request.origin.remoteHost != "127.0.0.1" && call.request.origin.remoteHost != "::1") {
                    return@post call.respond(HttpStatusCode.NotFound)
                }
                val host = call.request.headers[HttpHeaders.Host] ?: ""
                val origin = call.request.headers[HttpHeaders.Origin] ?: ""
                val expected = "http://localhost:${settings.port}"
                if (host != "localhost:${settings.port}" || origin != expected || call.request.headers["X-Launcher-Token"] != token) {
                    return@post call.respond(HttpStatusCode.Forbidden)
                }
                val body = runCatching {
                    val stream = call.receiveStream()
                    JSONObject(stream.use { withContext(Dispatchers.IO) { it.readBytesBounded(256) } }.toString(Charsets.UTF_8))
                }.getOrNull()
                    ?: return@post call.respond(HttpStatusCode.BadRequest)
                val requestedPort = body.optInt("port", -1)
                if (requestedPort !in 1024..65535) return@post call.respond(HttpStatusCode.BadRequest, "Invalid port")
                if (requestedPort != settings.port) {
                    val priorEngine = engine ?: return@post call.respond(HttpStatusCode.ServiceUnavailable, "Server is not running")
                    val replacement = try {
                        withContext(Dispatchers.IO) {
                            embeddedServer(CIO, host = "127.0.0.1", port = requestedPort, module = { configureGameRoutes() })
                                .also { it.start(wait = false) }
                        }
                    } catch (e: Exception) {
                        return@post call.respondText("Could not bind port $requestedPort: ${e.message}", status = HttpStatusCode.Conflict)
                    }
                    val oldPort = settings.port
                    settings.port = requestedPort
                    try {
                        GrandVConfig.save(context, settings)
                        engine = replacement
                    } catch (e: Exception) {
                        settings.port = oldPort
                        runCatching { replacement.stop(250, 750, java.util.concurrent.TimeUnit.MILLISECONDS) }
                        return@post call.respondText("Could not save new port: ${e.message}", status = HttpStatusCode.InternalServerError)
                    }
                    val nextUrl = "http://localhost:${settings.port}/launcher.html#local-launch=$token"
                    GrandVRuntime.started = GrandVRuntime.started?.copy(url = nextUrl, shareUrl = nextUrl)
                    // The existing connection must be allowed to send its redirect payload first.
                    kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                        delay(1200)
                        runCatching { priorEngine.stop(500, 1500, java.util.concurrent.TimeUnit.MILLISECONDS) }
                        GrandVDiagnostics.record("Server", "Local listener moved from port $oldPort to $requestedPort")
                    }
                }
                call.respondText(JSONObject().put("url", "http://localhost:${settings.port}/launcher.html#local-launch=$token").toString(), ContentType.Application.Json)
            }
            webSocket("/relay") {
                val activeRelay = relay
                if (activeRelay == null) {
                    close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "Multiplayer is disabled"))
                    return@webSocket
                }
                val origin = call.request.headers[HttpHeaders.Origin]
                val host = call.request.headers[HttpHeaders.Host]
                val expected = if (effectivePublicOrigin.isNotBlank()) effectivePublicOrigin.trimEnd('/')
                    else "${if (tls != null || directTls != null) "https" else "http"}://$host"
                if (origin != expected) {
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "WebSocket origin does not match game website")); return@webSocket
                }
                val relaySession = this
                val clientIp = call.request.origin.remoteHost
                val refresher = kotlinx.coroutines.CoroutineScope(coroutineContext).launch {
                    while (true) {
                        delay(30_000)
                        if (!admitClient(clientIp)) {
                            try { relaySession.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Maximum clients reached")) }
                            catch (_: Exception) { }
                            break
                        }
                    }
                }
                try { activeRelay.handle(relaySession, expected) }
                finally { refresher.cancel() }
            }
            get("/") { serveAsset("") }
            head("/") { serveAsset("") }
            get("/{path...}") { serveAsset(call.parameters.getAll("path")?.joinToString("/") ?: "") }
            head("/{path...}") { serveAsset(call.parameters.getAll("path")?.joinToString("/") ?: "") }
        }
    }

    private suspend fun ApplicationCall.serveBatch() {
        try {
            val body = receiveStream().use { stream -> withContext(Dispatchers.IO) { stream.readBytesBounded(1024 * 1024) } }
            val rows = JSONArray(body.toString(Charsets.UTF_8))
            require(rows.length() <= 1000) { "Too many batch runs" }
            val (selected, lengths, total) = withContext(Dispatchers.IO) {
                val chunks = mutableListOf<ByteArray>()
                val byteLengths = JSONArray()
                var aggregate = 0L
                for (i in 0 until rows.length()) {
                    val item = rows.getJSONArray(i)
                    require(item.length() == 3) { "Invalid batch row" }
                    val name = item.getString(0)
                    val start = item.getLong(1); val end = item.getLong(2)
                    require(start >= 0 && end >= start && name.split('/').none { it.isBlank() || it == "." || it == ".." || '\\' in it }) { "Invalid range or path" }
                    val file = assets.find("data/$name") ?: error("Batch asset not found: $name")
                    val size = file.length()
                    val from = start.coerceAtMost(size)
                    val endExclusive = if (end == Long.MAX_VALUE) Long.MAX_VALUE else end + 1
                    val toExclusive = endExclusive.coerceAtMost(size)
                    val count = (toExclusive - from).coerceAtLeast(0)
                    aggregate = Math.addExact(aggregate, count)
                    require(aggregate <= 64L * 1024 * 1024) { "Batch exceeds 64 MiB" }
                    val chunk = assets.readRange(file, from, count.toInt())
                    require(chunk.size == count.toInt()) { "Batch asset read was incomplete: $name" }
                    chunks.add(chunk)
                    byteLengths.put(count)
                }
                Triple(chunks, byteLengths, aggregate)
            }
            val raw = ByteArrayOutputStream(total.toInt())
            selected.forEach { raw.write(it) }
            val gzip = request.queryParameters["gz"] == "1"
            val output = if (gzip) ByteArrayOutputStream().also { gz -> GZIPOutputStream(gz).use { it.write(raw.toByteArray()) } }.toByteArray() else raw.toByteArray()
            response.headers.append("X-Run-Lengths", (0 until lengths.length()).joinToString(",") { lengths.getLong(it).toString() })
            if (gzip) response.headers.append(HttpHeaders.ContentEncoding, "gzip")
            respondBytes(output, ContentType.Application.OctetStream)
        } catch (e: Exception) { respondText(e.message ?: "Invalid batch", status = HttpStatusCode.BadRequest) }
    }

    private suspend fun ApplicationCall.serveUserdataPut() {
        try {
            val profile = parameters["profile"] ?: error("Missing profile")
            val encoded = parameters["encoded"] ?: error("Missing save path")
            val data = receiveStream().use { stream ->
                withContext(Dispatchers.IO) { stream.readBytesBounded(GrandVSaveStore.MAX_FILE) }
            }
            val mtime = request.headers["X-Userdata-Mtime"]?.toDoubleOrNull()
            withContext(Dispatchers.IO) { GrandVSaveStore(context).put(profile, encoded, data, mtime) }
            respond(HttpStatusCode.NoContent)
        } catch (e: Exception) { respondText(e.message ?: "Save rejected", status = HttpStatusCode.BadRequest) }
    }

    private suspend fun ApplicationCall.serveUserdataDelete() {
        try {
            val profile = parameters["profile"] ?: error("Missing profile")
            val encoded = parameters["encoded"] ?: error("Missing save path")
            withContext(Dispatchers.IO) { GrandVSaveStore(context).delete(profile, encoded) }
            respond(HttpStatusCode.NoContent)
        } catch (e: Exception) { respondText(e.message ?: "Delete rejected", status = HttpStatusCode.BadRequest) }
    }

    private suspend fun ApplicationCall.serveAsset(requested: String) {
        serveAssetInternal(requested)
    }

    private suspend fun ApplicationCall.serveAssetInternal(requested: String) {
        val ip = request.origin.remoteHost
        val decoded = Uri.decode(requested.substringBefore('?')).trimStart('/')
        val pathParts = decoded.split('/').dropLastWhile { it.isEmpty() }
        if (decoded.contains('\\') || decoded.contains('\u0000') || pathParts.any { it == ".." || it == "." || it.isEmpty() })
            return respond(HttpStatusCode.BadRequest, "Invalid asset path")
        val relative = if (decoded.isEmpty()) "launcher.html" else decoded
        val target = (if (relative.endsWith('/')) assets.find(relative + "index.html") else assets.find(relative))
            ?: assets.find("$relative/index.html")
        if (target == null || !target.isFile) return respond(HttpStatusCode.NotFound, "Not found")
        val size = target.length()
        if (size < 0) return respond(HttpStatusCode.InternalServerError, "Unknown file size")
        val parsed = parseRange(request.headers[HttpHeaders.Range], size)
        if (request.headers[HttpHeaders.Range] != null && parsed == null) {
            response.headers.append(HttpHeaders.ContentRange, "bytes */$size")
            return respond(HttpStatusCode.RequestedRangeNotSatisfiable)
        }
        val start = parsed?.first ?: 0L
        val length = parsed?.second ?: size
        val status = if (parsed == null) HttpStatusCode.OK else HttpStatusCode.PartialContent
        if (parsed != null) response.headers.append(HttpHeaders.ContentRange, "bytes $start-${start + length - 1}/$size")
        val mime = mimeFor(target.name ?: relative)
        if (request.httpMethod == HttpMethod.Head) {
            respondOutputStream(contentType = ContentType.parse(mime), status = status, contentLength = length) { }
            return
        }
        respondOutputStream(contentType = ContentType.parse(mime), status = status, contentLength = length) {
            assets.open(target).use { input ->
                skipExactly(input, start)
                var remaining = length
                val buffer = ByteArray(16 * 1024)
                while (remaining > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) error("Asset was truncated while serving")
                    write(buffer, 0, read)
                    remaining -= read
                    throttle(ip, read)
                }
            }
        }
    }

    private fun admitClient(ip: String): Boolean = synchronized(clientsLock) {
        val now = System.currentTimeMillis()
        clients.entries.removeAll { now - it.value > 120_000 }
        if (!clients.containsKey(ip) && settings.maxClients > 0 && clients.size >= settings.maxClients) return@synchronized false
        clients[ip] = now
        true
    }

    private suspend fun throttle(ip: String, bytes: Int) {
        if (settings.speedMiB <= 0.0) return
        val rate = settings.speedMiB * 1024.0 * 1024.0
        val now = System.nanoTime()
        val next = synchronized(rateLock) {
            if (rateSchedule.size > 512) {
                val cutoff = now - 120_000_000_000L
                rateSchedule.entries.removeAll { it.value < cutoff }
            }
            val scheduled = (rateSchedule[ip] ?: now).coerceAtLeast(now) + (bytes / rate * 1_000_000_000.0).toLong()
            rateSchedule[ip] = scheduled
            scheduled
        }
        val nanos = next - now
        if (nanos > 0) delay(((nanos + 999_999L) / 1_000_000L).coerceAtLeast(1L))
    }

    private fun parseRange(header: String?, size: Long): Pair<Long, Long>? = AssetRange.parse(header, size)

    private fun skipExactly(input: InputStream, offset: Long) {
        var remaining = offset
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) remaining -= skipped
            else { if (input.read() == -1) error("Unexpected EOF while seeking asset range"); remaining-- }
        }
    }

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "wasm" -> "application/wasm"
        "js", "mjs" -> "text/javascript; charset=utf-8"
        "json" -> "application/json; charset=utf-8"
        "html", "htm" -> "text/html; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "ogg" -> "audio/ogg"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "webm" -> "video/webm"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "ktx" -> "image/ktx"
        "ktx2" -> "image/ktx2"
        "bin", "dat" -> "application/octet-stream"
        else -> "application/octet-stream"
    }

    private fun isPrivateAddress(raw: String): Boolean = raw == "127.0.0.1" || raw == "::1" || raw.startsWith("10.") || raw.startsWith("192.168.") || raw.matches(Regex("172\\.(1[6-9]|2[0-9]|3[01])\\..*")) || raw.startsWith("169.254.")

    private fun InputStream.readBytesBounded(max: Int): ByteArray {
        val out = ByteArrayOutputStream(); val buf = ByteArray(8192); var total = 0
        while (true) {
            val n = read(buf); if (n < 0) break
            total += n; require(total <= max) { "Request body exceeds limit" }; out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private class AssetTree(context: Context, treeUri: Uri) {
        private val resolver = context.contentResolver
        private val selectedRoot: DocumentFile =
            DocumentFile.fromTreeUri(context, treeUri) ?: error("Cannot open selected tree")
        private fun gameSite(candidate: DocumentFile): DocumentFile? {
            val mirror = candidate.findFile("mirror")
            val site = mirror?.findFile("playgta5.com") ?: candidate.findFile("playgta5.com")
            val chosen = site ?: candidate
            return chosen.takeIf { it.findFile("launcher.html")?.isFile == true }
        }
        private val assetRoot: DocumentFile = run {
            val candidates = listOfNotNull(
                selectedRoot,
                selectedRoot.findFile("GrandV-assets"),
                selectedRoot.findFile("playgta5-offline")
            )
            candidates.firstOrNull { gameSite(it) != null }
                ?: error("Could not locate mirror/playgta5.com/launcher.html. Select the completed GrandV-assets folder.")
        }
        private val base: DocumentFile = gameSite(assetRoot)
            ?: error("Could not locate mirror/playgta5.com/launcher.html")

        init { validatePackageManifest() }

        /** Mirrors the desktop launcher's grandv-assets-v1 completeness check when a manifest exists. */
        private fun validatePackageManifest() {
            val marker = assetRoot.findFile("grandv-assets.json") ?: return
            require(marker.isFile && marker.length() in 1..(8L * 1024 * 1024)) {
                "GrandV asset manifest is missing, empty, or larger than 8 MiB"
            }
            val bytes = open(marker).use { it.readBytesBounded(8 * 1024 * 1024) }
            val manifest = JSONObject(bytes.toString(Charsets.UTF_8))
            require(manifest.optString("format") == "grandv-assets-v1") {
                "Unsupported GrandV-assets package format"
            }
            val files = manifest.optJSONArray("files") ?: error("GrandV asset manifest has no files list")
            require(files.length() in 1..100_000) { "GrandV asset file list is empty or too large" }
            for (i in 0 until files.length()) {
                val row = files.optJSONArray(i) ?: error("Invalid GrandV asset manifest row $i")
                require(row.length() == 2) { "Invalid GrandV asset manifest row $i" }
                val relativeValue = row.opt(0)
                val relative = relativeValue as? String ?: error("Invalid path in GrandV asset manifest row $i")
                val rawSize = row.opt(1) as? Number ?: error("Invalid file size in GrandV asset manifest row $i")
                val expectedDouble = rawSize.toDouble()
                require(expectedDouble.isFinite() && expectedDouble >= 0.0 &&
                    expectedDouble < 9.223372036854776E18 && expectedDouble % 1.0 == 0.0) {
                    "Invalid file size in GrandV asset manifest row $i"
                }
                val expected = rawSize.toLong()
                require(expected >= 0L && expected.toDouble() == expectedDouble)
                require(relative.isNotBlank() && !relative.startsWith('/') && '\\' !in relative && '\u0000' !in relative &&
                    relative.split('/').all { it.isNotBlank() && it != "." && it != ".." }) {
                    "Unsafe or invalid path in GrandV asset manifest: $relative"
                }
                var file = assetRoot
                for (part in relative.split('/')) {
                    file = file.findFile(part) ?: error("GrandV-assets is incomplete: $relative is missing")
                }
                require(file.isFile && file.length() == expected) {
                    "GrandV-assets is incomplete: $relative is missing or has the wrong size"
                }
            }
        }

        fun launcherExists() = base.findFile("launcher.html")?.isFile == true
        fun find(relative: String): DocumentFile? {
            if (relative.isBlank()) return base
            if (relative.contains('\\') || relative.split('/').any { it.isBlank() || it == "." || it == ".." }) return null
            var node = base
            for (part in relative.split('/')) node = node.findFile(part) ?: return null
            return node
        }
        fun open(file: DocumentFile): InputStream = resolver.openInputStream(file.uri) ?: error("Cannot open ${file.name}")
        private fun InputStream.readBytesBounded(max: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = read(buffer)
                if (count < 0) break
                total = Math.addExact(total, count)
                require(total <= max) { "Input exceeds $max bytes" }
                out.write(buffer, 0, count)
            }
            return out.toByteArray()
        }
        fun readRange(file: DocumentFile, start: Long, length: Int): ByteArray {
            val out = ByteArrayOutputStream(length)
            open(file).use { input ->
                var left = start
                while (left > 0) { val skipped = input.skip(left); if (skipped > 0) left -= skipped else { if (input.read() == -1) return out.toByteArray(); left-- } }
                val buffer = ByteArray(8192); var remaining = length
                while (remaining > 0) { val n = input.read(buffer, 0, minOf(buffer.size, remaining)); if (n < 0) break; out.write(buffer, 0, n); remaining -= n }
            }
            return out.toByteArray()
        }
    }
}

