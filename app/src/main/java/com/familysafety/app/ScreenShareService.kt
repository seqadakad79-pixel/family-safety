package com.familysafety.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.BatteryManager
import android.content.IntentFilter
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import java.nio.ByteBuffer
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Consensual live screen share session.
 * Started ONLY from MainActivity after the user taps Start and approves the
 * Android MediaProjection consent dialog (shown every session; the token is
 * never stored or reused). While active: persistent notification with Stop,
 * plus a floating Stop button when overlay permission was granted.
 * Stops on Stop tap, notification Stop, Pause sharing, or system revocation.
 */
class ScreenShareService : Service() {
    companion object {
        const val ACTION_START = "com.familysafety.app.SCREEN_START"
        const val ACTION_STOP = "com.familysafety.app.SCREEN_STOP"
        @Volatile var active = false
        @Volatile var frames = 0L
        @Volatile var lastFrame: Bitmap? = null
        @Volatile var onStateChanged: (() -> Unit)? = null
        @Volatile var uploadedFrames = 0L
        @Volatile var relayStatus = ""
        @Volatile var uploadedBytes = 0L
        @Volatile var uploadKbps = 0
        @Volatile var qualityLabel = "Medium 540p"
        @Volatile var effectiveFps = 0.0
        @Volatile var reconnectAttempts = 0
        @Volatile var batteryPaused = false

        fun stop(ctx: Context) {
            try { ctx.startService(Intent(ctx, ScreenShareService::class.java).setAction(ACTION_STOP)) } catch (_: Exception) {}
        }
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var overlay: Button? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastUploadMs = 0L
    @Volatile private var uploadBusy = false
    private var uploadSeq = 0L
    private var adaptiveLevel = 1 // 0 Low, 1 Medium, 2 High (capped by user choice)
    private var nextRetryMs = 0L
    private var sessionStartMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSession(); return START_NOT_STICKY }
        val resultCode = intent?.getIntExtra("resultCode", 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra("data", Intent::class.java)
        else @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        if (resultCode == 0 || data == null) { stopSelf(); return START_NOT_STICKY }

        startForegroundWithNotification()
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            projection = mpm.getMediaProjection(resultCode, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSession() }
            }, handler)
            val metrics = resources.displayMetrics
            val w = minOf(metrics.widthPixels, 900)
            val h = (metrics.heightPixels.toLong() * w / metrics.widthPixels).toInt().coerceAtLeast(1)
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            reader?.setOnImageAvailableListener({ r ->
                try {
                    val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                    frames++
                    val now = System.currentTimeMillis()
                    if (now - lastUploadMs >= frameIntervalMs()) { // adaptive relay + preview
                        lastUploadMs = now
                        val plane = img.planes[0]
                        val rowStride = plane.rowStride; val pixelStride = plane.pixelStride
                        val buf: ByteBuffer = plane.buffer
                        val full = Bitmap.createBitmap(rowStride / pixelStride, h, Bitmap.Config.ARGB_8888)
                        full.copyPixelsFromBuffer(buf)
                        val bmp = if (full.width > w) Bitmap.createBitmap(full, 0, 0, w, h) else full
                        lastFrame = Bitmap.createScaledBitmap(bmp, 270, (270 * h / w).coerceAtLeast(1), true)
                        uploadFrame(bmp)
                        handler.post { onStateChanged?.invoke() }
                    }
                    img.close()
                } catch (_: Exception) {}
            }, handler)
            virtualDisplay = projection?.createVirtualDisplay(
                "FamilySafetyScreen", w, h, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, handler
            )
            active = true; frames = 0; uploadedFrames = 0; uploadedBytes = 0; uploadKbps = 0; reconnectAttempts = 0; batteryPaused = false; uploadSeq = 0; lastUploadMs = 0; nextRetryMs = 0; sessionStartMs = System.currentTimeMillis(); adaptiveLevel = userQualityLevel(); relayStatus = relayConfigured()
            getSharedPreferences("family_safety", MODE_PRIVATE).edit()
                .putBoolean("screen_active", true).apply()
            showFloatingStop()
            onStateChanged?.invoke()
        } catch (e: Exception) {
            stopSession()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26)
            nm?.createNotificationChannel(NotificationChannel("screen", "Live screen share", NotificationManager.IMPORTANCE_HIGH))
        val stopIntent = PendingIntent.getService(
            this, 5, Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 6, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n: Notification = Notification.Builder(this, "screen")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Live screen share is ON")
            .setContentText("Your family can view only while this session is active. Tap Stop to end.")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(77, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(77, n)
    }

    private fun showFloatingStop() {
        if (!Settings.canDrawOverlays(this)) return
        try {
            val wm = getSystemService(WindowManager::class.java) ?: return
            val btn = Button(this).apply {
                text = "■ Stop screen share"; textSize = 14f
                setOnClickListener { stopSession() }
            }
            val type = if (Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 60 }
            wm.addView(btn, lp); overlay = btn
        } catch (_: Exception) {}
    }

    private fun stopSession() {
        if (active) postStopToRelay()
        active = false
        getSharedPreferences("family_safety", MODE_PRIVATE).edit()
            .putBoolean("screen_active", false).apply()
        try { overlay?.let { getSystemService(WindowManager::class.java)?.removeView(it) } } catch (_: Exception) {}
        overlay = null
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        virtualDisplay = null; reader = null; projection = null; lastFrame = null
        onStateChanged?.invoke()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }


    private fun relayConfigured(): String {
        val prefs = getSharedPreferences("family_safety", MODE_PRIVATE)
        val server = prefs.getString("server", "") ?: ""
        val family = prefs.getString("family", "") ?: ""
        return if (server.isBlank() || family.isBlank())
            "Preview only: add family server URL + family code so the second phone can watch."
        else "Sending live frames to family server…"
    }
    private fun userQualityLevel(): Int =
        when (getSharedPreferences("family_safety", MODE_PRIVATE).getString("live_quality", "medium")) {
            "low" -> 0; "high" -> 2; else -> 1
        }
    private fun frameIntervalMs(): Long = when (adaptiveLevel) { 0 -> 1000L; 2 -> 350L; else -> 500L }
    private fun batterySaverActive(): Boolean {
        val prefs = getSharedPreferences("family_safety", MODE_PRIVATE)
        if (!prefs.getBoolean("battery_saver_pause", true)) return false
        val pm = getSystemService(PowerManager::class.java)
        if (pm?.isPowerSaveMode == true) return true
        val bm = getSystemService(BatteryManager::class.java)
        val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return level in 0..15 && !charging
    }
    private fun uploadFrame(bmp: Bitmap) {
        if (uploadBusy) return
        val now = System.currentTimeMillis()
        if (batterySaverActive()) {
            if (!batteryPaused) { batteryPaused = true; relayStatus = "Paused by Battery Saver — live view resumes automatically when Battery Saver is off or charging."; handler.post { onStateChanged?.invoke() } }
            return
        }
        if (batteryPaused) { batteryPaused = false; relayStatus = "Battery Saver off — live view resumed." }
        if (now < nextRetryMs) return
        val prefs = getSharedPreferences("family_safety", MODE_PRIVATE)
        val server = (prefs.getString("server", "") ?: "").trimEnd('/')
        val family = prefs.getString("family", "") ?: ""
        if (server.isBlank() || family.isBlank()) { relayStatus = relayConfigured(); return }
        // Adaptive: never above the user's selected quality.
        adaptiveLevel = minOf(adaptiveLevel, userQualityLevel())
        val level = adaptiveLevel
        val targetW = when (level) { 0 -> 360; 2 -> 720; else -> 540 }
        val jpegQ = when (level) { 0 -> 45; 2 -> 70; else -> 55 }
        qualityLabel = when (level) { 0 -> "Low 360p"; 2 -> "High 720p"; else -> "Medium 540p" } +
            if (level < userQualityLevel()) " (auto-lowered for your connection)" else ""
        uploadBusy = true
        val seq = ++uploadSeq
        val device = prefs.getString("device_id", "") ?: ""
        val name = prefs.getString("name", "Family member") ?: "Family member"
        thread {
            val started = System.currentTimeMillis()
            try {
                val targetH = (bmp.height * targetW / bmp.width).coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, jpegQ, out)
                val bytes = out.toByteArray()
                val body = JSONObject().apply {
                    put("family_code", family); put("device_id", device); put("name", name)
                    put("seq", seq); put("width", targetW); put("height", targetH)
                    put("image_base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                }.toString()
                val c = URL("$server/api/frame.php").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 8000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
                val code = c.responseCode
                try { c.inputStream.bufferedReader().readText() } catch (_: Exception) {}
                c.disconnect()
                val took = (System.currentTimeMillis() - started).coerceAtLeast(1)
                if (code in 200..299) {
                    uploadedFrames++; uploadedBytes += body.length
                    uploadKbps = (body.length * 8 / took).toInt()
                    reconnectAttempts = 0; nextRetryMs = 0
                    val elapsedSec = ((System.currentTimeMillis() - sessionStartMs) / 1000.0).coerceAtLeast(1.0)
                    effectiveFps = uploadedFrames / elapsedSec
                    // Adapt to measured upload speed.
                    if (took > 1400 && adaptiveLevel > 0) adaptiveLevel--
                    else if (took < 450 && adaptiveLevel < userQualityLevel()) adaptiveLevel++
                    relayStatus = "Live on family server — second phone can tap Watch Live."
                } else {
                    reconnectAttempts++
                    val backoff = minOf(15000L, 1000L shl minOf(reconnectAttempts, 4))
                    nextRetryMs = System.currentTimeMillis() + backoff
                    if (adaptiveLevel > 0) adaptiveLevel--
                    relayStatus = "Server rejected frame (HTTP $code). Reconnecting automatically in ${backoff / 1000}s (attempt $reconnectAttempts)…"
                }
            } catch (e: Exception) {
                reconnectAttempts++
                val backoff = minOf(15000L, 1000L shl minOf(reconnectAttempts, 4))
                nextRetryMs = System.currentTimeMillis() + backoff
                if (adaptiveLevel > 0) adaptiveLevel--
                relayStatus = "Connection lost. Reconnecting automatically in ${backoff / 1000}s (attempt $reconnectAttempts)…"
            } finally { uploadBusy = false; handler.post { onStateChanged?.invoke() } }
        }
    }
    private fun postStopToRelay() {
        val prefs = getSharedPreferences("family_safety", MODE_PRIVATE)
        val server = (prefs.getString("server", "") ?: "").trimEnd('/')
        val family = prefs.getString("family", "") ?: ""
        if (server.isBlank() || family.isBlank()) return
        val body = JSONObject().apply {
            put("family_code", family); put("device_id", prefs.getString("device_id", ""))
            put("name", prefs.getString("name", "Family member")); put("action", "stop")
        }.toString()
        thread {
            try {
                val c = URL("$server/api/frame.php").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 8000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
                try { c.inputStream.bufferedReader().readText() } catch (_: Exception) {}
                c.disconnect()
            } catch (_: Exception) {}
        }
    }

    override fun onDestroy() { if (active) stopSession(); super.onDestroy() }
}
