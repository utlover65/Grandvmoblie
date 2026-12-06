package com.utlover65.grandvandroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

object GrandVRuntime {
    @Volatile var server: GrandVServer? = null
    @Volatile var started: GrandVServer.Started? = null
    @Volatile var status: String = "Stopped"
    @Volatile var cloudflared: Cloudflared? = null
}

class GameHostService : Service() {
    companion object {
        const val EXTRA_TREE_URI = "tree_uri"
        const val EXTRA_SETTINGS = "settings_json"
        const val ACTION_STATUS = "com.utlover65.grandvandroid.STATUS"
        const val ACTION_STOP = "com.utlover65.grandvandroid.STOP"
        const val ACTION_INSTALL_TUNNEL = "com.utlover65.grandvandroid.INSTALL_TUNNEL"
        const val ACTION_START_TUNNEL = "com.utlover65.grandvandroid.START_TUNNEL"
        const val ACTION_STOP_TUNNEL = "com.utlover65.grandvandroid.STOP_TUNNEL"
        private const val CHANNEL = "grandv_host"
        private const val NOTIFICATION_ID = 7
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private var server: GrandVServer? = null
    private var cloudflared: Cloudflared? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        GrandVDiagnostics.initialize(this)
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "GrandV local game host", NotificationManager.IMPORTANCE_LOW)
            )
        }
        cloudflared = Cloudflared(this).also { GrandVRuntime.cloudflared = it }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopHosting(); return START_NOT_STICKY }
            ACTION_INSTALL_TUNNEL -> { startForegroundCompat(); installTunnelBinary(); return START_STICKY }
            ACTION_START_TUNNEL -> { startForegroundCompat(); startTunnel(); return START_STICKY }
            ACTION_STOP_TUNNEL -> {
                startForegroundCompat()
                scope.launch {
                    lifecycleMutex.withLock {
                        cloudflared?.stop()
                        val currentServer = server
                        currentServer?.resetTunnelOrigin()
                        val current = GrandVRuntime.started
                        if (current != null && currentServer != null) {
                            GrandVRuntime.started = current.copy(url = currentServer.gameUrl(), shareUrl = currentServer.shareUrl())
                        }
                        publish("Cloudflare Quick Tunnel stopped")
                        if (currentServer == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId) }
                        else updateForegroundNotification("GrandV local server is still running")
                    }
                }
                return START_NOT_STICKY
            }
        }
        // START_STICKY recovery: use the persisted SAF grant and settings if Android recreates this service.
        val rawTree = intent?.getStringExtra(EXTRA_TREE_URI) ?: GrandVHostState.loadTree(this)?.toString()
        val rawSettings = intent?.getStringExtra(EXTRA_SETTINGS) ?: GrandVConfig.load(this).json().toString()
        if (rawTree.isNullOrBlank() || rawSettings.isNullOrBlank()) {
            publish("Cannot start: missing game folder or settings")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startForegroundCompat()
        val uri = Uri.parse(rawTree)
        val settings = runCatching { settingsFromJson(JSONObject(rawSettings)) }.getOrElse {
            publish("Invalid settings: ${it.message}"); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId); return START_NOT_STICKY
        }
        GrandVConfig.save(this, settings)
        scope.launch {
            lifecycleMutex.withLock {
                try {
                    cloudflared?.stop()
                    server?.stop()
                    server = null
                    releaseHostLocks()
                    GrandVRuntime.server = null
                    GrandVRuntime.started = null
                    val next = GrandVServer(this@GameHostService, uri, settings)
                    val result = next.start()
                    server = next
                    GrandVRuntime.server = next
                    GrandVRuntime.started = result
                    if (settings.multiplayer && settings.accessCode.isBlank()) {
                        settings.accessCode = result.accessCode
                        GrandVConfig.save(this@GameHostService, settings)
                    }
                    acquireHostLocks(settings)
                    updateForegroundNotification("GrandV local game server is running")
                    publish("Server running: ${result.url}")
                    if (settings.quickTunnel) {
                        if (cloudflared?.installed() == true) startTunnel()
                        else publish("Server running locally. Install cloudflared before starting a Quick Tunnel.")
                    }
                } catch (e: Exception) {
                    server?.stop()
                    server = null
                    releaseHostLocks()
                    GrandVRuntime.server = null
                    GrandVRuntime.started = null
                    GrandVDiagnostics.record("Server", "Start failed: ${e.stackTraceToString()}")
                    publish("Server failed: ${e.message ?: e.javaClass.simpleName}")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    private fun settingsFromJson(j: JSONObject) = GrandVSettings(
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

    private fun startForegroundCompat() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
            else Notification.Builder(this)
        val stop = PendingIntent.getService(this, 2, Intent(this, GameHostService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = builder.setContentTitle("GrandV Android host")
            .setContentText("Starting game server…")
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateForegroundNotification(message: String) {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
            else Notification.Builder(this)
        val stop = PendingIntent.getService(this, 2, Intent(this, GameHostService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = builder.setContentTitle("GrandV Android host")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun installTunnelBinary() {
        scope.launch {
            try {
                cloudflared?.install { line -> publish(line) }
                publish("Android cloudflared runtime check passed. Start the server, then start Quick Tunnel.")
                if (server != null) updateForegroundNotification("GrandV local game server is running")
            } catch (e: Exception) { publish("Cloudflared check failed: ${e.message}") }
            finally {
                if (server == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
            }
        }
    }

    private fun startTunnel() {
        if (server == null) {
            publish("Start the game server before starting Cloudflare Quick Tunnel.")
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return
        }
        scope.launch {
            lifecycleMutex.withLock {
                try {
                    val activeServer = server ?: error("The local game server stopped before the tunnel could start")
                    val manager = cloudflared ?: error("Cloudflared manager is unavailable")
                    val publicUrl = manager.start(activeServer.port(), { publish(it) }) {
                        activeServer.resetTunnelOrigin()
                        val current = GrandVRuntime.started
                        if (current != null) GrandVRuntime.started = current.copy(url = activeServer.gameUrl(), shareUrl = activeServer.shareUrl())
                        publish("Cloudflare tunnel process exited; local server remains running")
                    }
                    check(manager.running()) { "cloudflared exited while starting the tunnel" }
                    activeServer.setPublicOrigin(publicUrl)
                    val current = GrandVRuntime.started
                    if (current != null) GrandVRuntime.started = current.copy(url = "$publicUrl/launcher.html", shareUrl = "$publicUrl/launcher.html")
                    publish("Public game link: $publicUrl/launcher.html")
                } catch (e: Exception) {
                    publish("Could not start Quick Tunnel: ${e.message}")
                }
            }
        }
    }

    private fun stopHosting() {
        scope.launch {
            lifecycleMutex.withLock {
                cloudflared?.stop()
                server?.stop(); server = null
                releaseHostLocks()
                GrandVRuntime.server = null; GrandVRuntime.started = null
                publish("Server stopped")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun acquireHostLocks(settings: GrandVSettings) {
        runCatching {
            val power = getSystemService(POWER_SERVICE) as PowerManager
            if (cpuWakeLock?.isHeld != true) {
                cpuWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GrandV:HostCpu").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }.onFailure { publish("CPU wake lock unavailable: ${it.message}") }
        if (settings.audience == "lan" || settings.audience == "external") {
            runCatching {
                val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
                if (wifiLock?.isHeld != true) {
                    @Suppress("DEPRECATION")
                    wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "GrandV:HostWifi").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }
            }.onFailure { publish("Wi-Fi performance lock unavailable: ${it.message}") }
        }
    }

    private fun releaseHostLocks() {
        runCatching { if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        cpuWakeLock = null
        wifiLock = null
    }

    private fun publish(message: String) {
        GrandVRuntime.status = message
        GrandVDiagnostics.record("Launcher", message)
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName).putExtra("status", message))
    }

    override fun onDestroy() {
        cloudflared?.stop(); cloudflared = null
        server?.stop(); server = null
        releaseHostLocks()
        GrandVRuntime.cloudflared = null
        GrandVRuntime.server = null; GrandVRuntime.started = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
