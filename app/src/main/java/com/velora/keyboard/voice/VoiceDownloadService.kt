package com.velora.keyboard.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject
import kotlin.concurrent.thread

class VoiceDownloadService : Service() {

    companion object {
        // Voice-only broadcast namespace; handwriting never listens to this action or extras.
        const val ACTION_PROGRESS = "com.velora.keyboard.voice.action.DOWNLOAD_PROGRESS"
        const val EXTRA_STATUS = "com.velora.keyboard.voice.extra.STATUS"
        const val EXTRA_DONE = "com.velora.keyboard.voice.extra.DONE"

        private const val CHANNEL_ID = "velora_voice_download"
        private const val MANIFEST_URL = "https://raw.githubusercontent.com/kyro25101997-design/VELORA-Keyboard-/fix/ios-clean-myanmar-diacritic-keycaps/model-manifests/nara-sar.json"
        private const val VERSION_PREFS = "velora_model_versions"
        private const val VERSION_KEY = "nara_sar_version"
        private const val NOTIFICATION_ID = 2026
        private const val TAG = "VoiceDownloadService"

        private const val MODEL_URL =
            "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/onnx/acoustic.onnx"
        private const val LM_URL =
            "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/language.lm"
        private const val CONFIG_URL =
            "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/sar.json"
        private const val LICENSE_URL =
            "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/LICENSE"
        private const val NOTICE_URL =
            "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/NOTICE"

        private const val MODEL_SHA = "f16c6e4bc3274699004bef99af18bb4be08add6ec7d8b0a036fa48210cdab058"
        private const val LM_SHA = "a3d35159009285b32973acbfea40ebc1dd03df71032b83119217f255d4ce3558"
        private const val CONFIG_SHA = "2ccd3f72f3db378ec2a2749d99ed8e28e532a356d8ed0ab634c2962f75852571"
        private const val LICENSE_SHA = "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"
        private const val NOTICE_SHA = "5608e30fea7207e29fdf6f5b8c9d071f74593fe8410af85df19af67597a12fb6"

        @Volatile var isDownloading: Boolean = false
            private set
        @Volatile var latestStatus: String = ""
            private set
    }

    private val notificationManager by lazy {
        getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    }

    @Suppress("DEPRECATION")
    private val activeModelDirectory: File
        get() = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "VELORA_Voice_Model"
        )
    private var stagingDirectory: File? = null
    private val modelDirectory: File get() = stagingDirectory ?: activeModelDirectory
    private data class ModelAsset(val name: String, val url: String, val hash: String, val labelKey: String)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (isDownloading) return START_NOT_STICKY

        isDownloading = true
        updateStatus(com.velora.keyboard.i18n.AppStrings.text(this, "voice_service_start"), false)
        startForeground(NOTIFICATION_ID, buildNotification(latestStatus, true))

        thread(name = "VELORA-Voice-Download") {
            var success = false
            var staging: File? = null
            try {
                check(!NaraSarRuntime.isBusy()) {
                    "Voice model update deferred while Nara SAR is recording, preparing, or transcribing"
                }
                val manifest = fetchManifest()
                val installedVersion = getSharedPreferences(VERSION_PREFS, MODE_PRIVATE).getString(VERSION_KEY, null)
                if (isModelComplete(activeModelDirectory, manifest.second)) {
                    if (installedVersion != manifest.first) {
                        getSharedPreferences(VERSION_PREFS, MODE_PRIVATE).edit().putString(VERSION_KEY, manifest.first).apply()
                    }
                    success = true
                    updateStatus(com.velora.keyboard.i18n.AppStrings.text(this, "voice_service_existing"), true)
                } else {
                    staging = File(activeModelDirectory.parentFile, "VELORA_Voice_Model.update")
                    if (staging.exists()) staging.deleteRecursively()
                    check(staging.mkdirs()) { "Cannot create staging directory" }
                    stagingDirectory = staging
                    manifest.second.forEachIndexed { index, asset ->
                        val oldFile = File(activeModelDirectory, asset.name)
                        val stagedFile = File(staging, asset.name)
                        if (oldFile.isFile && sha256(oldFile).equals(asset.hash, true)) {
                            oldFile.copyTo(stagedFile, overwrite = true)
                        }
                        val label = com.velora.keyboard.i18n.AppStrings.text(this, asset.labelKey)
                        downloadIfNeeded(asset.url, asset.name, asset.hash, label, reportStatus = index == 0 || asset.name == "sar.json")
                    }
                    check(isModelComplete(staging, manifest.second)) { "Staged model verification failed" }
                    activateStaging(staging)
                    stagingDirectory = null
                    getSharedPreferences(VERSION_PREFS, MODE_PRIVATE).edit().putString(VERSION_KEY, manifest.first).apply()
                    success = true
                    updateStatus(com.velora.keyboard.i18n.AppStrings.text(this, "voice_service_complete"), true)
                }
            } catch (error: Exception) {
                Log.e(TAG, "Voice model update failed; previous model retained", error)
                updateStatus(com.velora.keyboard.i18n.AppStrings.text(this, "voice_service_paused"), true)
            } finally {
                stagingDirectory = null
                staging?.takeIf { it.exists() }?.deleteRecursively()
                isDownloading = false
                if (!success && latestStatus == com.velora.keyboard.i18n.AppStrings.text(this, "voice_service_paused")) broadcastStatus(true)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun downloadIfNeeded(
        url: String, fileName: String, sha256: String, label: String,
        reportStatus: Boolean = true
    ) {
        val destination = File(modelDirectory, fileName)
        if (destination.exists() && sha256(destination).equals(sha256, true)) {
            if (reportStatus) updateStatus("$label: ${com.velora.keyboard.i18n.AppStrings.text(this, "voice_service_existing")}", false)
            return
        }
        if (destination.exists()) destination.delete()
        downloadResumable(url, destination, sha256, label, reportStatus)
    }

    private fun downloadResumable(
        url: String,
        destination: File,
        expectedSha256: String,
        label: String,
        reportStatus: Boolean = true
    ) {
        val part = File(destination.parentFile, destination.name + ".part")
        if (part.exists() && sha256(part).equals(expectedSha256, true)) {
            if (destination.exists()) destination.delete()
            if (!part.renameTo(destination)) {
                part.copyTo(destination, overwrite = true)
                part.delete()
            }
            if (reportStatus) updateStatus("$label: 100% ✓", false)
            return
        }
        var connection: HttpURLConnection? = null
        try {
            val existing = if (part.exists()) part.length() else 0L
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 25_000
                readTimeout = 120_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "VELORA-Keyboard/1.0")
                if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
            }
            connection.connect()
            val response = connection.responseCode
            if (response == 416) {
                connection.disconnect()
                part.delete()
                error("Download range expired; restart the download to resume safely")
            }
            check(response == HttpURLConnection.HTTP_OK ||
                response == HttpURLConnection.HTTP_PARTIAL) {
                "Model server HTTP $response"
            }

            val append = existing > 0L && response == HttpURLConnection.HTTP_PARTIAL
            val currentBase = if (append) existing else 0L
            val contentRange = connection.getHeaderField("Content-Range")
            val total = contentRange?.substringAfterLast("/")?.toLongOrNull()
                ?: connection.contentLengthLong.let { if (it > 0L) it + currentBase else -1L }

            connection.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = currentBase
                    var lastPercent = -1
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        val percent = if (total > 0L) {
                            ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                        } else -1
                        val status = if (percent >= 0) "$label: $percent%" else
                            "$label: ${downloaded / (1024 * 1024)} MB ${com.velora.keyboard.i18n.AppStrings.text(this, "voice_service_downloading_mb")}"
                        if (reportStatus && (percent != lastPercent || percent < 0)) {
                            lastPercent = percent
                            updateStatus(status, false)
                        }
                    }
                    output.fd.sync()
                }
            }

            check(part.exists() && part.length() > 0L) { "$label ဖိုင်အလွတ်ဖြစ်နေသည်" }
            val actual = sha256(part)
            if (!actual.equals(expectedSha256, true)) {
                part.delete()
                error("$label SHA-256 စစ်ဆေးမှု မအောင်မြင်ပါ")
            }
            if (destination.exists()) destination.delete()
            if (!part.renameTo(destination)) {
                part.copyTo(destination, overwrite = true)
                part.delete()
            }
            if (reportStatus) updateStatus("$label: 100% ✓", false)
        } finally {
            connection?.disconnect()
        }
    }

    private fun fetchManifest(): Pair<String, List<ModelAsset>> {
        val connection = URL(MANIFEST_URL).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "VELORA-Keyboard/1.0")
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "Manifest HTTP " + connection.responseCode }
            val root = JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            check(root.optInt("schemaVersion") == 1) { "Unsupported manifest schema" }
            val version = root.getString("version")
            val array = root.getJSONArray("files")
            val assets = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                val name = item.getString("name")
                val url = item.getString("url")
                val hash = item.getString("sha256").lowercase()
                val label = item.getString("labelKey")
                check(name.matches(Regex("[A-Za-z0-9._-]+"))) { "Invalid asset name" }
                check(url.startsWith("https://")) { "Asset URL must use HTTPS" }
                check(hash.matches(Regex("[a-f0-9]{64}"))) { "Invalid asset checksum" }
                ModelAsset(name, url, hash, label)
            }
            check(assets.map { it.name }.toSet().containsAll(setOf("acoustic.onnx", "language.lm", "sar.json", "LICENSE", "NOTICE"))) {
                "Manifest missing required Nara SAR files"
            }
            return version to assets
        } finally {
            connection.disconnect()
        }
    }

    private fun isModelComplete(directory: File, assets: List<ModelAsset>): Boolean =
        assets.all { asset ->
            val file = File(directory, asset.name)
            file.isFile && file.length() > 0L && sha256(file).equals(asset.hash, true)
        }

    private fun activateStaging(staging: File) {
        val active = activeModelDirectory
        val backup = File(active.parentFile, "VELORA_Voice_Model.previous")
        if (backup.exists()) check(backup.deleteRecursively()) { "Cannot remove previous backup" }
        if (active.exists()) check(active.renameTo(backup)) { "Cannot preserve previous model" }
        if (!staging.renameTo(active)) {
            if (backup.exists()) backup.renameTo(active)
            error("Cannot activate verified model")
        }
        // Keep the previous verified model as a rollback copy until a later successful update.
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun updateStatus(status: String, done: Boolean) {
        latestStatus = status
        val percent = Regex("(\\d{1,3})%").find(status)?.groupValues?.get(1)?.toIntOrNull()
            ?.coerceIn(0, 100) ?: -1
        notificationManager.notify(
            NOTIFICATION_ID,
            buildNotification(status, !done && isDownloading, percent)
        )
        broadcastStatus(done)
    }

    private fun broadcastStatus(done: Boolean) {
        sendBroadcast(
            Intent(ACTION_PROGRESS).apply {
                setPackage(packageName)
                putExtra(EXTRA_STATUS, latestStatus)
                putExtra(EXTRA_DONE, done)
            }
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "VELORA Voice Model Download",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "Nara SAR offline voice model download progress" }
            )
        }
    }

    private fun buildNotification(
        status: String,
        ongoing: Boolean,
        percent: Int = -1
    ): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("VELORA Offline Voice")
            .setContentText(status)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .apply {
                if (ongoing) {
                    if (percent >= 0) setProgress(100, percent, false)
                    else setProgress(0, 0, true)
                } else {
                    setProgress(0, 0, false)
                }
            }
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
