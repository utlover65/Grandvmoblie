package com.utlover65.grandvandroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.documentfile.provider.DocumentFile
import org.libtorrent4j.SessionManager
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.io.FileInputStream
import kotlin.concurrent.thread

class TorrentDownloadService : Service() {

    companion object {
        const val ACTION_START = "com.utlover65.grandvandroid.TORRENT_START"
        const val ACTION_STATUS = "com.utlover65.grandvandroid.TORRENT_STATUS"
        const val EXTRA_TREE_URI = "torrent_tree_uri"

        private const val CHANNEL = "grandv_torrent"
        private const val NOTIFICATION_ID = 18
        private const val INFO_HASH =
            "60a2d95f23154e4f7c75a965307133c24d9c7178"
    }

    @Volatile private var running = false
    @Volatile private var manager: SessionManager? = null

    override fun onCreate() {
        super.onCreate()

        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(
                    NotificationChannel(
                        CHANNEL,
                        "GrandV asset download",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        if (intent?.action != ACTION_START) return START_NOT_STICKY

        val tree = intent.getStringExtra(EXTRA_TREE_URI)
            ?: return START_NOT_STICKY

        startForeground(
            NOTIFICATION_ID,
            notification("Preparing BitTorrent engine")
        )

        if (!running) {
            running = true
            thread(name = "grandv-bittorrent") {
                download(Uri.parse(tree))
            }
        }

        return START_STICKY
    }

    private fun download(destination: Uri) {
        val root = File(filesDir, "grandv-torrent").apply {
            mkdirs()
        }

        val session = SessionManager()
        manager = session

        try {
            require(Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
                "This torrent engine requires Android ARM64."
            }

            publish("Starting torrent session...")
            session.start()

            session.download(
                "magnet:?xt=urn:btih:60a2d95f23154e4f7c75a965307133c24d9c7178\BuildConfigValues.ASSET_MAGNETdn=GrandV-assets",
                root,
                torrent_flags_t()
            )

            val hash = Sha1Hash.parseHex(INFO_HASH)

            while (true) {
                val handle = session.find(hash)

                if (handle == null || !handle.isValid) {
                    publish("Connecting to torrent peers and retrieving metadata...")
                    Thread.sleep(1500)
                    continue
                }

                val status = handle.status(true)
                val percent =
                    (status.progress() * 100f).toInt().coerceIn(0, 100)

                val peers = status.numPeers().coerceAtLeast(0)
                val speed = status.downloadRate().coerceAtLeast(0)

                val message =
                    "GrandV-assets: $percent% | $peers peers | ${speed / 1024} KB/s"

                publish(message)
                updateNotification(message)

                if (status.isFinished()) break

                Thread.sleep(1000)
            }

            publish("Download complete. Copying files...")
            session.stop()
            manager = null

            val source = findAssetRoot(root)
                ?: error("Could not find the downloaded GrandV launcher files.")

            copyFiles(source, destination)

            publish("GrandV-assets downloaded successfully.")
            updateNotification("Download complete")

        } catch (error: Throwable) {
            runCatching { session.stop() }
            manager = null

            val reason = error.message ?: error.javaClass.simpleName
            publish("Torrent error: $reason")
            updateNotification("Download failed: $reason")

        } finally {
            running = false
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    private fun findAssetRoot(root: File): File? {
        fun search(directory: File, depth: Int): File? {
            if (
                File(directory, "mirror/playgta5.com/launcher.html").isFile ||
                File(directory, "playgta5.com/launcher.html").isFile
            ) return directory

            if (depth <= 0) return null

            return directory.listFiles()
                ?.filter { it.isDirectory }
                ?.firstNotNullOfOrNull { search(it, depth - 1) }
        }

        return search(root, 5)
    }

    private fun copyFiles(source: File, treeUri: Uri) {
        val destination =
            DocumentFile.fromTreeUri(this, treeUri)
                ?: error("Destination folder is inaccessible.")

        require(destination.canWrite()) {
            "Android did not grant permission to write to that folder."
        }

        val target =
            destination.findFile("GrandV-assets")
                ?: destination.createDirectory("GrandV-assets")
                ?: error("Could not create GrandV-assets folder.")

        fun copyDirectory(from: File, to: DocumentFile) {
            val children = from.listFiles()
                ?: error("Cannot read ${from.name}")

            for (child in children) {
                val name = child.name ?: continue

                require(
                    name != "." &&
                    name != ".." &&
                    '/' !in name &&
                    '\\' !in name
                ) {
                    "Unsafe filename in torrent."
                }

                if (child.isDirectory) {
                    val sub =
                        to.findFile(name)
                            ?: to.createDirectory(name)
                            ?: error("Cannot create folder $name")

                    copyDirectory(child, sub)

                } else if (child.isFile) {
                    to.findFile(name)?.delete()

                    val output =
                        to.createFile("application/octet-stream", name)
                            ?: error("Cannot create file $name")

                    contentResolver.openOutputStream(
                        output.uri,
                        "w"
                    )?.use { stream ->
                        FileInputStream(child).use { input ->
                            val buffer = ByteArray(128 * 1024)

                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                stream.write(buffer, 0, count)
                            }
                        }
                    } ?: error("Cannot write file $name")
                }
            }
        }

        copyDirectory(source, target)
    }

    private fun notification(message: String): Notification {
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("GrandV-assets")
            .setContentText(message)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification(message))
    }

    private fun publish(message: String) {
        sendBroadcast(
            Intent(ACTION_STATUS)
                .setPackage(packageName)
                .putExtra("status", message)
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { manager?.stop() }
        manager = null
        super.onDestroy()
    }
}
