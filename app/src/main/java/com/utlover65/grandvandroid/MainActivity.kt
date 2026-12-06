package com.utlover65.grandvandroid

import android.annotation.SuppressLint

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.security.KeyChain
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.EnumMap
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var folderLine: TextView
    private var selectedTree: Uri? = null
    private var statusReceiverRegistered = false
    private var openWhenStarted = false
    private var waitForTunnelUrl = false
    private val chooseAssets = 4101
    private val chooseTlsStore = 4102
    private val chooseTorrentDestination = 4103

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == TorrentDownloadService.ACTION_STATUS) {
                val message = intent.getStringExtra("status") ?: "Torrent status unavailable"
                status.text = "Status: $message"
                return
            }
            if (intent?.action == GameHostService.ACTION_STATUS) {
                val message = intent.getStringExtra("status") ?: GrandVRuntime.status
                status.text = message
                updateFolderLine()
                if (openWhenStarted) {
                    val failed = message.contains("failed", ignoreCase = true) ||
                        message.contains("could not", ignoreCase = true) ||
                        message.contains("cannot start", ignoreCase = true)
                    val ready = if (waitForTunnelUrl) {
                        message.startsWith("Public game link:") ||
                            message.startsWith("Server running locally.") ||
                            (failed && GrandVRuntime.started != null)
                    } else GrandVRuntime.started != null && message.startsWith("Server running:")
                    if (ready) {
                        openWhenStarted = false
                        waitForTunnelUrl = false
                        Handler(Looper.getMainLooper()).postDelayed({ openGame() }, 250)
                    } else if (failed) {
                        openWhenStarted = false
                        waitForTunnelUrl = false
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GrandVDiagnostics.initialize(this)
        selectedTree = getPreferences(MODE_PRIVATE).getString("tree_uri", null)?.let(Uri::parse)
        requestNotificationPermissionIfNeeded()
        buildUi()
    }

    override fun onStart() {
        super.onStart()
        if (!statusReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(GameHostService.ACTION_STATUS)
                addAction(TorrentDownloadService.ACTION_STATUS)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerStatusReceiverLegacy(filter)
            statusReceiverRegistered = true
        }
        refreshStatus()
    }

    @Suppress("DEPRECATION")
    private fun registerStatusReceiverLegacy(filter: IntentFilter) {
        registerReceiver(statusReceiver, filter)
    }

    override fun onStop() {
        if (statusReceiverRegistered) {
            runCatching { unregisterReceiver(statusReceiver) }
            statusReceiverRegistered = false
        }
        super.onStop()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 30, 24, 24)
            setBackgroundColor(0xFF101820.toInt())
        }
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(TextView(this).apply {
            text = "GRAND-V"
            textSize = 32f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        body.addView(TextView(this).apply {
            text = "ANDROID HOST • GAME CLIENT LAUNCHER"
            textSize = 12f
            setTextColor(0xFF8CA6BD.toInt())
            letterSpacing = 0.08f
        })
        status = TextView(this).apply {
            text = "Status: ${GrandVRuntime.status}"
            textSize = 15f
            setTextColor(0xFFE7EEF5.toInt())
            setPadding(0, 24, 0, 8)
        }
        folderLine = TextView(this).apply {
            text = folderSummary()
            textSize = 12f
            setTextColor(0xFF9FB3C8.toInt())
            setPadding(0, 0, 0, 16)
        }
        body.addView(status); body.addView(folderLine)
        section(body, "JOIN A GAME")
        body.addView(actionButton("Join using a game link") { showJoinDialog() })
        section(body, "GAME FILES")
        body.addView(actionButton("1   Get GrandV-assets (torrent)") { openTorrent() })
        body.addView(actionButton("Copy GrandV-assets magnet link") {
            copy(BuildConfigValues.ASSET_MAGNET)
            Toast.makeText(this, "Asset magnet link copied", Toast.LENGTH_SHORT).show()
        })
        body.addView(actionButton("2   Select downloaded GrandV-assets folder") { chooseGameFolder() })
        section(body, "HOST CONTROLS")
        body.addView(actionButton("Start server") { startHost() })
        body.addView(actionButton("Start server & open game") { startHost(openWhenReady = true) })
        body.addView(actionButton("Stop server") { stopHosting() })
        body.addView(actionButton("Open game in browser") { openGame() })
        body.addView(actionButton("Advanced server settings") { showAdvancedSettings() })
        body.addView(actionButton("Import direct HTTPS certificate (.p12 / .pfx)") { chooseDirectTlsStore() })
        section(body, "SHARING & NETWORK")
        body.addView(actionButton("Find LAN servers") { findLanServers() })
        body.addView(actionButton("Share game link + QR") { showShareDialog() })
        body.addView(actionButton("Install / share LAN trust certificate") { showCertificateOptions() })
        body.addView(actionButton("Verify Cloudflare Quick Tunnel binary") { serviceAction(GameHostService.ACTION_INSTALL_TUNNEL) })
        body.addView(actionButton("Start Cloudflare Quick Tunnel") { serviceAction(GameHostService.ACTION_START_TUNNEL) })
        body.addView(actionButton("Stop Cloudflare Quick Tunnel") { serviceAction(GameHostService.ACTION_STOP_TUNNEL) })
        section(body, "COMPATIBILITY")
        body.addView(actionButton("Check this browser for GrandV features") { openCompatibilityCheck() })
        section(body, "DIAGNOSTICS")
        body.addView(actionButton("Console output") { showConsole() })
        body.addView(actionButton("Troubleshooting & compatibility") { showTroubleshooting() })
        body.addView(actionButton("Support the GrandV project (donation addresses)") { showDonationAddresses() })
        body.addView(actionButton("Project links") { showProjectLinks() })
        scroll.addView(body)
        page.addView(scroll, LinearLayout.LayoutParams(-1, -1))
        setContentView(page)
    }

    private fun section(parent: LinearLayout, label: String) {
        parent.addView(TextView(this).apply {
            text = label
            textSize = 11f
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xFF60C5D8.toInt())
            setPadding(0, 18, 0, 5)
        })
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = 4; bottomMargin = 4
        }
    }

    private fun folderSummary(): String {
        val uri = selectedTree ?: return "Game folder: not selected"
        val root = runCatching { DocumentFile.fromTreeUri(this, uri) }.getOrNull()
        return "Game folder: ${root?.name ?: "selected"} • ${if (root != null && hasGameEntry(root)) "entry point verified" else "entry point not found"}"
    }

    private fun refreshStatus() {
        status.text = "Status: ${GrandVRuntime.status}"
        updateFolderLine()
    }

    private fun updateFolderLine() {
        val running = GrandVRuntime.started
        folderLine.text = if (running == null) folderSummary() else
            "Hosting: ${running.shareUrl}\nPort: ${GrandVRuntime.server?.port() ?: GrandVConfig.load(this).port} • Audience: ${running.audience} • Multiplayer: ${if (GrandVConfig.load(this).multiplayer) "on" else "off"}"
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 501)
        }
    }

    private fun showJoinDialog() {
        val input = EditText(this).apply {
            setSingleLine(true)
            hint = "https://host.example/launcher.html"
            textSize = 15f
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 8, 20, 0)
            addView(input, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Join a GrandV host")
            .setMessage("Paste the game link shared by the host. Private LAN servers may require the host's matching trust certificate first.")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val raw = input.text.toString().trim()
                        val parsed = runCatching { java.net.URI(raw) }.getOrNull()
                        val valid = parsed != null && parsed.scheme in setOf("http", "https") &&
                            !parsed.host.isNullOrBlank() && parsed.userInfo == null &&
                            (parsed.port == -1 || parsed.port in 1..65535) && raw.none { it.code < 32 }
                        if (!valid) {
                            input.error = "Enter a valid http:// or https:// game link"
                            return@setOnClickListener
                        }
                        val androidUri = Uri.parse(raw)
                        val finalUri = if (parsed!!.rawPath.isNullOrEmpty() || parsed.rawPath == "/") {
                            androidUri.buildUpon().encodedPath("/launcher.html").build()
                        } else androidUri
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, finalUri))
                            setStatus("Opened host link in browser")
                            dialog.dismiss()
                        } catch (e: Exception) {
                            setStatus("No browser could open the link: ${e.message}")
                        }
                    }
                }
                dialog.show()
            }
    }

    private fun openTorrent() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        try {
            startActivityForResult(pick, chooseTorrentDestination)
        } catch (e: Exception) {
            setStatus("Could not open download destination picker: ${e.message}")
        }
    }

    private fun startBuiltInTorrent(destination: Uri) {
        val intent = Intent(this, TorrentDownloadService::class.java).apply {
            action = TorrentDownloadService.ACTION_START
            putExtra(TorrentDownloadService.EXTRA_TREE_URI, destination.toString())
        }

        try {
            androidx.core.content.ContextCompat.startForegroundService(this, intent)
            setStatus("Starting built-in GrandV-assets torrent downloader…")
        } catch (e: Exception) {
            setStatus("Could not start torrent downloader: ${e.message}")
        }
    }

    private fun chooseGameFolder() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(pick, chooseAssets)
    }

    private fun hasGameEntry(root: DocumentFile): Boolean {
        fun candidateHasEntry(candidate: DocumentFile): Boolean {
            val mirror = candidate.findFile("mirror")
            val site = mirror?.findFile("playgta5.com") ?: candidate.findFile("playgta5.com")
            return (site ?: candidate).findFile("launcher.html")?.isFile == true
        }
        return candidateHasEntry(root) ||
            root.findFile("GrandV-assets")?.let(::candidateHasEntry) == true ||
            root.findFile("playgta5-offline")?.let(::candidateHasEntry) == true
    }

    @SuppressLint("WrongConstant")
    @Deprecated("Android framework callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == chooseTlsStore && resultCode == RESULT_OK) {
            data?.data?.let { promptForTlsPassword(it) }
            return
        }
        if (requestCode == chooseTorrentDestination && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            try {
                contentResolver.takePersistableUriPermission(uri, flags)
            } catch (e: Exception) {
                setStatus("Could not retain destination folder permission: ${e.message}")
                return
            }
            startBuiltInTorrent(uri)
            return
        }

        if (requestCode == chooseAssets && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            try { contentResolver.takePersistableUriPermission(uri, flags) } catch (_: Exception) { }
            selectedTree = uri
            getPreferences(MODE_PRIVATE).edit().putString("tree_uri", uri.toString()).apply()
            GrandVHostState.saveTree(this, uri)
            folderLine.text = folderSummary()
            setStatus(if (folderLine.text.contains("verified")) "GrandV game folder selected" else "Selected folder does not contain mirror/playgta5.com/launcher.html")
        }
    }


    private fun chooseDirectTlsStore() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/x-pkcs12"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/x-pkcs12", "application/octet-stream"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { startActivityForResult(pick, chooseTlsStore) }
        catch (e: Exception) { setStatus("Could not open certificate picker: ${e.message}") }
    }

    private fun promptForTlsPassword(uri: Uri) {
        val password = EditText(this).apply {
            hint = "PKCS#12 password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val label = TextView(this).apply {
            text = "The certificate is copied into this app's private storage. The password is encrypted with Android Keystore. The certificate must be valid for the HTTPS hostname configured in Advanced server settings."
            textSize = 13f
            setTextColor(0xFF536579.toInt())
            setPadding(4, 4, 4, 12)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 8, 20, 0)
            addView(label)
            addView(password, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Import HTTPS certificate")
            .setMessage("Enter the PKCS#12 / PFX export password.")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Verify and import", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pass = password.text.toString()
                if (pass.isEmpty()) { password.error = "Password required"; return@setOnClickListener }
                setStatus("Verifying and importing HTTPS certificate…")
                thread(name = "GrandV-import-pkcs12") {
                    val result = runCatching {
                        val bytes = contentResolver.openInputStream(uri)?.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(16 * 1024)
                            var total = 0
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                total += n
                                require(total <= 16 * 1024 * 1024) { "PKCS#12 file exceeds 16 MiB" }
                                out.write(buffer, 0, n)
                            }
                            out.toByteArray()
                        } ?: error("Could not read selected certificate file")
                        val store = java.security.KeyStore.getInstance("PKCS12")
                        store.load(bytes.inputStream(), pass.toCharArray())
                        val alias = java.util.Collections.list(store.aliases()).firstOrNull { store.isKeyEntry(it) }
                            ?: error("PKCS#12 file contains no private-key entry")
                        val cert = store.getCertificate(alias) as? java.security.cert.X509Certificate
                            ?: error("PKCS#12 entry does not contain an X.509 certificate")
                        cert.checkValidity()
                        val current = GrandVConfig.load(this)
                        val currentHost = runCatching { java.net.URI(current.publicOrigin).host }.getOrNull()
                        if (!currentHost.isNullOrBlank()) {
                            val names = cert.subjectAlternativeNames.orEmpty().mapNotNull { row ->
                                if (row.size > 1 && row[0] == 2) row[1]?.toString() else null
                            }
                            val matches = names.any { name ->
                                name.equals(currentHost, true) ||
                                    (name.startsWith("*.") && currentHost.endsWith(name.substring(1), true) &&
                                        currentHost.removeSuffix(name.substring(1)).none { it == '.' })
                            }
                            require(matches) { "Certificate SAN does not match $currentHost" }
                        }
                        val targetDir = File(filesDir, "direct-https").apply { mkdirs() }
                        val target = File(targetDir, "server.p12")
                        val part = File(targetDir, "server.p12.new")
                        part.writeBytes(bytes)
                        if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
                        val updated = current.copy(
                            audience = "external",
                            quickTunnel = false,
                            directHttps = true,
                            encryptedTlsPassword = GrandVSecrets.encrypt(pass)
                        )
                        GrandVConfig.save(this, updated)
                        "Imported certificate for ${cert.subjectX500Principal.name} (alias: $alias). Configure the exact HTTPS origin, then restart the server."
                    }
                    runOnUiThread {
                        result.onSuccess {
                            dialog.dismiss()
                            setStatus(it)
                        }.onFailure {
                            setStatus("Certificate import failed: ${it.message}")
                            Toast.makeText(this, it.message ?: "Import failed", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun startHost(openWhenReady: Boolean = false) {
        openWhenStarted = false
        waitForTunnelUrl = false
        val tree = selectedTree
        if (tree == null) { setStatus("Select the downloaded game folder first"); return }
        val root = runCatching { DocumentFile.fromTreeUri(this, tree) }.getOrNull()
        if (root == null || !hasGameEntry(root)) { setStatus("Folder is missing mirror/playgta5.com/launcher.html"); return }
        val settings = GrandVConfig.load(this)
        val settingsError = settings.validate()
        if (settingsError != null) { setStatus(settingsError); return }
        if (settings.directHttps && !File(filesDir, "direct-https/server.p12").isFile) {
            setStatus("Direct HTTPS is enabled but its imported PKCS#12 file is missing")
            return
        }
        GrandVHostState.saveTree(this, tree)
        if (openWhenReady) {
            openWhenStarted = true
            waitForTunnelUrl = settings.quickTunnel && settings.audience == "external"
        }
        val intent = Intent(this, GameHostService::class.java)
            .putExtra(GameHostService.EXTRA_TREE_URI, tree.toString())
            .putExtra(GameHostService.EXTRA_SETTINGS, settings.json().toString())
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            setStatus("Starting server…")
        } catch (e: Exception) { setStatus("Could not start server: ${e.message}") }
    }

    private fun stopHosting() {
        val intent = Intent(this, GameHostService::class.java).setAction(GameHostService.ACTION_STOP)
        try {
            startService(intent)
            setStatus("Stopping server…")
        } catch (e: Exception) {
            setStatus("Could not stop server: ${e.message}")
        }
    }

    private fun openGame() {
        val started = GrandVRuntime.started
        if (started == null) { setStatus("Start the server first"); return }
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(started.url))) }
        catch (e: Exception) { setStatus("Browser could not open game URL: ${e.message}") }
    }

    private fun showAdvancedSettings() {
        val s = GrandVConfig.load(this)
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 8) }
        val scroll = ScrollView(this)
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val audience = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("This device only", "LAN / local network", "Public HTTPS origin / reverse proxy"))
            setSelection(when (s.audience) { "lan" -> 1; "external" -> 2; else -> 0 })
        }
        formLabel(form, "Audience") ; form.addView(audience)
        val port = textField(form, "Host port", s.port.toString(), "8787")
        val maxClients = textField(form, "Maximum distinct clients (0 = unlimited)", s.maxClients.toString())
        val maxConnections = textField(form, "Maximum concurrent HTTP requests / relay sessions (0 = HTTP unlimited; relay cap 64)", s.maxConnections.toString())
        val speed = textField(form, "Bandwidth limit per source IP (MiB/s, 0 = unlimited)", s.speedMiB.toString())
        val multiplayer = CheckBox(this).apply { text = "Enable experimental two-player multiplayer relay"; isChecked = s.multiplayer; setTextColor(0xFF253648.toInt()) }
        form.addView(multiplayer)
        val quickTunnel = CheckBox(this).apply { text = "Start Cloudflare Quick Tunnel when server starts"; isChecked = s.quickTunnel; setTextColor(0xFF253648.toInt()) }
        form.addView(quickTunnel)
        val code = textField(form, "Multiplayer access code (4–128 ASCII characters)", s.accessCode)
        val directHttps = CheckBox(this).apply { text = "Serve public HTTPS directly using the imported PKCS#12 certificate"; isChecked = s.directHttps; setTextColor(0xFF253648.toInt()) }
        form.addView(directHttps)
        val origin = textField(form, "Public HTTPS origin (direct certificate or reverse proxy)", s.publicOrigin, "https://example.com")
        val help = TextView(this).apply {
            text = "LAN mode generates a private CA and serves HTTPS. Direct HTTPS requires an imported .p12/.pfx certificate whose SAN matches the public hostname and a reachable port. Otherwise leave direct HTTPS off and use a trusted HTTPS reverse proxy or temporary Quick Tunnel. Reverse proxies must forward /relay WebSockets and preserve COOP/COEP headers. Quick Tunnels are temporary test links, not a production service. Public hosting exposes this device's network endpoint; only host on a network you are allowed to administer and share the link with intended players."
            textSize = 12f; setTextColor(0xFF536579.toInt()); setPadding(0, 12, 0, 6)
        }
        form.addView(help)
        scroll.addView(form); outer.addView(scroll)
        val dialog = android.app.AlertDialog.Builder(this).setTitle("Advanced server settings")
            .setView(outer).setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val updated = s.copy(
                    audience = when (audience.selectedItemPosition) { 1 -> "lan"; 2 -> "external"; else -> "device" },
                    port = port.text.toString().toIntOrNull() ?: -1,
                    maxClients = maxClients.text.toString().toIntOrNull() ?: -1,
                    maxConnections = maxConnections.text.toString().toIntOrNull() ?: -1,
                    speedMiB = speed.text.toString().toDoubleOrNull() ?: Double.NaN,
                    multiplayer = multiplayer.isChecked,
                    quickTunnel = quickTunnel.isChecked,
                    directHttps = directHttps.isChecked,
                    accessCode = code.text.toString().trim(),
                    publicOrigin = origin.text.toString().trim()
                )
                if (updated.multiplayer && updated.accessCode.isEmpty()) updated.accessCode = GrandVConfig.randomCode()
                val error = updated.validate() ?: if (updated.directHttps && !File(filesDir, "direct-https/server.p12").isFile) "Import a PKCS#12 certificate first" else null
                if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                else {
                    GrandVConfig.save(this, updated)
                    setStatus("Settings saved. Restart the server to apply them.")
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun formLabel(parent: LinearLayout, text: String) {
        parent.addView(TextView(this).apply { this.text = text; textSize = 13f; setTextColor(0xFF253648.toInt()); setPadding(0, 9, 0, 2) })
    }

    private fun textField(parent: LinearLayout, label: String, value: String, hint: String = ""): EditText {
        formLabel(parent, label)
        return EditText(this).apply {
            setSingleLine(true); setText(value); this.hint = hint
            textSize = 14f
            parent.addView(this, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun serviceAction(action: String) {
        val intent = Intent(this, GameHostService::class.java).setAction(action)
        try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent) }
        catch (e: Exception) { setStatus("Service action failed: ${e.message}") }
    }

    private fun findLanServers() {
        setStatus("Searching the local network for GrandV hosts…")
        thread(name = "GrandV-discovery-client") {
            val result = runCatching { LanDiscovery.discover(this) }
            runOnUiThread {
                result.onSuccess { rows ->
                    if (rows.isEmpty()) { setStatus("No LAN servers replied. Ensure the host and this tablet are on the same Wi-Fi/LAN."); return@onSuccess }
                    showLanResults(rows)
                }.onFailure { setStatus("LAN discovery failed: ${it.message}") }
            }
        }
    }

    private fun showLanResults(rows: List<LanDiscovery.Found>) {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 6, 14, 6) }
        val scroll = ScrollView(this)
        rows.forEach { row ->
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(6, 12, 6, 12) }
            card.addView(TextView(this).apply { text = row.name.ifBlank { "GrandV host" }; textSize = 16f; setTextColor(0xFF233447.toInt()) })
            card.addView(TextView(this).apply { text = row.url; textSize = 12f; setTextColor(0xFF52677C.toInt()) })
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.addView(Button(this@MainActivity).apply { text = "Open"; isAllCaps = false; setOnClickListener {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(row.url))) } catch (e: Exception) { setStatus(e.message ?: "Could not open host") }
            } })
            if (row.fingerprint.isNotBlank() && row.url.startsWith("https://")) {
                buttons.addView(Button(this@MainActivity).apply { text = "Get trust certificate"; isAllCaps = false; setOnClickListener { fetchAndInstallCertificate(row) } })
            }
            card.addView(buttons); panel.addView(card)
            panel.addView(View(this).apply { setBackgroundColor(0x22334455); layoutParams = LinearLayout.LayoutParams(-1, 1) })
        }
        scroll.addView(panel)
        android.app.AlertDialog.Builder(this).setTitle("LAN hosts (${rows.size})").setView(scroll).setPositiveButton("Done", null).show()
        setStatus("Found ${rows.size} LAN host(s)")
    }

    private fun fetchAndInstallCertificate(found: LanDiscovery.Found) {
        setStatus("Fetching the LAN root certificate…")
        thread(name = "GrandV-fetch-certificate") {
            val outcome = runCatching {
                val uri = Uri.parse(found.url)
                val host = uri.host ?: error("Missing host")
                val httpsPort = uri.port.takeIf { it > 0 } ?: 443
                val infoUrl = URL("http://$host:${httpsPort + 1}/__lan/certificate-info")
                val infoConnection = infoUrl.openConnection() as HttpURLConnection
                infoConnection.connectTimeout = 7000; infoConnection.readTimeout = 7000
                val info = JSONObject(infoConnection.inputStream.bufferedReader().use { it.readText() })
                infoConnection.disconnect()
                val certUrl = URL("http://$host:${httpsPort + 1}/__lan/certificate.cer")
                val certConnection = certUrl.openConnection() as HttpURLConnection
                certConnection.connectTimeout = 7000; certConnection.readTimeout = 12000
                val bytes = certConnection.inputStream.use { it.readBytes() }
                certConnection.disconnect()
                val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(":") { "%02X".format(it) }
                require(actual.equals(found.fingerprint, true) && actual.equals(info.optString("sha256"), true)) { "Certificate fingerprint mismatch. Do not install it." }
                bytes
            }
            runOnUiThread {
                outcome.onSuccess { installCertificate(it, "GrandV LAN Root") }
                    .onFailure { setStatus("Certificate retrieval failed: ${it.message}") }
            }
        }
    }

    private fun showCertificateOptions() {
        val options = arrayOf("Install certificate on this Android device", "Share certificate file", "Show SHA-256 fingerprint")
        android.app.AlertDialog.Builder(this).setTitle("LAN trust certificate").setItems(options) { _, which ->
            val cert = LanTls.rootDer(this)
            if (cert == null) { setStatus("No LAN certificate exists yet. Start the server in LAN mode first."); return@setItems }
            when (which) {
                0 -> installCertificate(cert, "GrandV LAN Root")
                1 -> shareCertificate(cert)
                2 -> {
                    val fp = MessageDigest.getInstance("SHA-256").digest(cert).joinToString(":") { "%02X".format(it) }
                    android.app.AlertDialog.Builder(this).setTitle("LAN root fingerprint").setMessage(fp)
                        .setPositiveButton("Copy") { _, _ -> copy(fp); Toast.makeText(this, "Fingerprint copied", Toast.LENGTH_SHORT).show() }
                        .setNegativeButton("Close", null).show()
                }
            }
        }.show()
    }

    private fun installCertificate(cert: ByteArray, name: String) {
        try {
            val intent = KeyChain.createInstallIntent().apply {
                putExtra(KeyChain.EXTRA_CERTIFICATE, cert)
                putExtra(KeyChain.EXTRA_NAME, name)
            }
            startActivity(intent)
            setStatus("Android certificate installer opened. Confirm only when the fingerprint matches the host.")
        } catch (e: Exception) { setStatus("Could not open Android certificate installer: ${e.message}") }
    }

    private fun shareCertificate(cert: ByteArray) {
        try {
            val dir = File(cacheDir, "exports").apply { mkdirs() }
            val file = File(dir, "grandv-lan-root-ca.cer").apply { writeBytes(cert) }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pkix-cert"; putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(contentResolver, "GrandV LAN Root", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share LAN trust certificate"))
        } catch (e: Exception) { setStatus("Could not share certificate: ${e.message}") }
    }

    private fun showShareDialog() {
        val running = GrandVRuntime.started
        if (running == null) { setStatus("Start the server before sharing a game link"); return }
        if (running.audience == "device") {
            setStatus("This host is restricted to this device. Switch to LAN or public hosting before sharing it.")
            return
        }
        val link = running.shareUrl
        val message = buildString {
            append("GrandV game link:\n$link")
            append("\n\nPlayer instructions:\n1. Open this link in a compatible browser.\n2. For a private LAN host, install the host's root certificate only after verifying its SHA-256 fingerprint.\n3. Enter the host's multiplayer access code when prompted.")
            if (running.accessCode.isNotBlank()) append("\n\nMultiplayer access code:\n${running.accessCode}")
            if (running.fingerprint.isNotBlank()) append("\n\nLAN root CA SHA-256:\n${running.fingerprint}")
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 10, 18, 8) }
        val image = ImageView(this).apply { setImageBitmap(qrBitmap(link, 720)); adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER }
        row.addView(image, LinearLayout.LayoutParams(-1, 520))
        row.addView(TextView(this).apply { text = message; textSize = 13f; setTextColor(0xFF233447.toInt()); setPadding(4, 12, 4, 4) })
        android.app.AlertDialog.Builder(this).setTitle("Share GrandV")
            .setView(row)
            .setPositiveButton("Copy invitation") { _, _ -> copy(message); Toast.makeText(this, "Invitation copied", Toast.LENGTH_SHORT).show() }
            .setNeutralButton("Share…") { _, _ -> shareText(message) }
            .setNegativeButton("Close", null).show()
    }

    private fun qrBitmap(text: String, size: Int): android.graphics.Bitmap {
        val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java).apply {
            put(EncodeHintType.MARGIN, 2); put(EncodeHintType.CHARACTER_SET, "UTF-8")
        }
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) pixels[y * size + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        return android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, size, 0, 0, size, size)
        }
    }

    private fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        startActivity(Intent.createChooser(intent, "Share GrandV invitation"))
    }

    private fun copy(text: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("GrandV", text))
    }

    private fun openCompatibilityCheck() {
        val started = GrandVRuntime.started
        if (started == null) { setStatus("Start the server before checking browser compatibility"); return }
        val base = runCatching { java.net.URI(started.url) }.getOrNull()
        if (base == null) { setStatus("Could not parse the active game URL"); return }
        val checkUri = Uri.parse(started.url).buildUpon()
            .encodedPath("/__grandv/device-check")
            .fragment(null)
            .build()
        try { startActivity(Intent(Intent.ACTION_VIEW, checkUri)) }
        catch (e: Exception) { setStatus("Could not open browser check: ${e.message}") }
    }

    private fun showConsole() {
        val view = TextView(this).apply {
            text = GrandVDiagnostics.read(this@MainActivity)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFFDAE4ED.toInt())
            setBackgroundColor(0xFF111A24.toInt())
            setPadding(14, 14, 14, 14)
        }
        val scroll = ScrollView(this)
        scroll.addView(view)
        val follow = CheckBox(this).apply {
            text = "Follow new output"
            isChecked = true
            setTextColor(0xFF253648.toInt())
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 4, 12, 4)
            addView(follow)
            addView(scroll, LinearLayout.LayoutParams(-1, 560))
        }
        val dialog = android.app.AlertDialog.Builder(this).setTitle("Console output (UTC)").setView(panel)
            .setPositiveButton("Close", null)
            .setNeutralButton("Copy", null)
            .setNegativeButton("Clear", null)
            .create()
        val handler = Handler(Looper.getMainLooper())
        val refresh = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                if (follow.isChecked) {
                    val atBottom = scroll.getChildAt(0)?.let { scroll.scrollY + scroll.height >= it.height - 24 } ?: true
                    view.text = GrandVDiagnostics.read(this@MainActivity)
                    if (atBottom) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                }
                handler.postDelayed(this, 750)
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                copy(GrandVDiagnostics.read(this))
                Toast.makeText(this, "Console copied", Toast.LENGTH_SHORT).show()
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                GrandVDiagnostics.clear(this)
                view.text = "Console cleared."
                setStatus("Console cleared")
            }
            handler.post(refresh)
        }
        dialog.setOnDismissListener { handler.removeCallbacks(refresh) }
        dialog.show()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showTroubleshooting() {
        val guidance = listOf(
            "ASSET FOLDER" to "Choose the completed GrandV-assets directory, not its torrent archive. It must contain mirror/playgta5.com/launcher.html. When grandv-assets.json exists, the host checks its manifest and file sizes before starting.",
            "GAME WILL NOT START" to "A healthy local server does not mean the browser supports the game. Upstream mobile support is experimental. Open Check this browser for GrandV features in the same browser. WebGPU, BC texture compression, WebAssembly, cross-origin isolation, SharedArrayBuffer, memory and GPU-driver support all matter. The checker cannot prove every engine feature.",
            "STUCK LOADING / MISSING ASSETS" to "Check that the torrent reached 100% and that the selected folder is the actual download root. Stop the host, reopen the folder picker and select the directory directly containing mirror/. Watch Console output for 404s and asset read failures. Do not delete saves to fix a missing asset.",
            "LAN SERVER NOT FOUND" to "Keep both devices on the same Wi-Fi/LAN. Guest Wi-Fi, AP/client isolation, VPNs, mobile hotspot restrictions and router firewall rules can block UDP broadcast discovery on port 8014. You can still join by entering the host's HTTPS URL manually.",
            "LAN CERTIFICATE WARNING" to "LAN mode uses a private certificate authority. Fetch the certificate from the host, compare its SHA-256 fingerprint with the host over a trusted channel, then install it. Browsers may require the CA to be trusted in Android system settings. Never install a certificate whose fingerprint does not match.",
            "MULTIPLAYER DOES NOT CONNECT" to "Enable multiplayer on the host. Both players must use the same game build, supported map and exact room name, plus the host's access code. Rooms are limited to two peers. A room check does not reserve a slot while a player loads. The relay is experimental.",
            "PUBLIC HOSTING" to "Quick Tunnels are temporary and have no uptime guarantee. Direct HTTPS requires a valid PKCS#12/PFX certificate whose SAN matches the public hostname and a reachable forwarded port. Reverse-proxy mode requires the proxy to run on the same Android device because the backend binds to loopback; a remote proxy cannot reach it. All public modes must preserve /relay WebSockets and COOP/COEP headers.",
            "BANDWIDTH / CONNECTION LIMITS" to "Zero means unlimited (except the relay's fixed 64-session ceiling and Cloudflare Quick Tunnel's 200 in-flight request ceiling). Bandwidth is MiB/s per observed source IP. A proxy may make all visitors share one source IP. Set a limit below the device's actual upload capacity and remember the tablet's Wi-Fi and thermal limits.",
            "SAVES" to "Saves are stored in this app's private storage. /userdata has a 32 MiB per-file and 64 MiB per-profile limit. Reinstalling the app or clearing its storage removes those local saves. Export backups from the game before changing host address or browser profile.",
            "BATTERY / BACKGROUND" to "Hosting holds a foreground notification and wake locks while active, which can use additional battery. Keep the notification visible. Android may still stop processes under aggressive vendor battery management; exempt this app from battery optimization when hosting for longer sessions.",
            "REPORT A BUG" to "Open Console output, copy the relevant log, and include the phone/tablet model, Android version, browser version, audience mode, and the first error. Never post private certificate keys or multiplayer access codes. Use the upstream project links for support channels."
        )
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 8, 18, 8) }
        guidance.forEach { (title, body) ->
            panel.addView(TextView(this).apply {
                text = title
                textSize = 13f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(0xFF14798D.toInt())
                setPadding(0, 12, 0, 3)
            })
            panel.addView(TextView(this).apply {
                text = body
                textSize = 13f
                setTextColor(0xFF354A5F.toInt())
                setPadding(0, 0, 0, 4)
            })
        }
        val scroll = ScrollView(this).apply { addView(panel) }
        android.app.AlertDialog.Builder(this).setTitle("Troubleshooting & compatibility")
            .setView(scroll).setPositiveButton("Close", null).show()
    }

    private fun showDonationAddresses() {
        val wallets = listOf(
            Triple("Bitcoin (BTC)", "Bitcoin", "bc1qnqfnr93zvtujvvkmqpalvzqm64v32m38ug43sn"),
            Triple("Ethereum (ETH)", "Ethereum", "0x41B9D4A23ff9Fc10934F1890fc70bee649a53ed2"),
            Triple("TRON (TRX)", "TRON", "TZDmuBH2xnfKPALNRvkkhZsPDhM4BriFUZ"),
            Triple("Solana (SOL)", "Solana", "2QGxB8mYXUKunA338wZBfK4c1ZFiW7BMwkELMUScu8PB")
        )
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 8, 18, 8)
        }
        panel.addView(TextView(this).apply {
            text = "These are the project addresses published by the upstream launcher. Verify the network and address in your wallet before sending anything. This is optional and not required to download or play the game."
            textSize = 13f
            setTextColor(0xFF536579.toInt())
            setPadding(0, 0, 0, 12)
        })
        wallets.forEach { (label, network, address) ->
            panel.addView(TextView(this).apply {
                text = "$label • $network\n$address"
                textSize = 12f
                setTextColor(0xFF253648.toInt())
                setPadding(0, 10, 0, 4)
            })
            panel.addView(Button(this).apply {
                text = "Copy $label address"
                isAllCaps = false
                setOnClickListener {
                    copy(address)
                    Toast.makeText(this@MainActivity, "$label address copied", Toast.LENGTH_SHORT).show()
                }
            })
        }
        val scroll = ScrollView(this).apply { addView(panel) }
        android.app.AlertDialog.Builder(this)
            .setTitle("Support GrandV")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showProjectLinks() {
        val choices = arrayOf("Upstream GitHub project", "GrandV Telegram updates", "GrandV Discord community")
        val urls = arrayOf("https://github.com/SebasKitten/Grand-V", "https://t.me/reGRANDTA", "https://discord.gg/Td8Jdjw3Wf")
        android.app.AlertDialog.Builder(this).setTitle("Project links").setItems(choices) { _, index ->
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urls[index]))) }
                .onFailure { setStatus("Could not open link: ${it.message}") }
        }.show()
    }

    private fun setStatus(message: String) {
        status.text = "Status: $message"
        GrandVRuntime.status = message
    }
}
