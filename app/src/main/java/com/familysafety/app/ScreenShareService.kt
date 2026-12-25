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
            val w = metrics.widthPixels / 2; val h = metrics.heightPixels / 2
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            reader?.setOnImageAvailableListener({ r ->
                try {
                    val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                    frames++
                    val now = System.currentTimeMillis()
                    if (now - lastUploadMs >= 500L) { // ~2 fps relay + preview
                        lastUploadMs = now
                        val plane = img.planes[0]
                        val rowStride = plane.rowStride; val pixelStride = plane.pixelStride
                        val buf: ByteBuffer = plane.buffer
                        val full = Bitmap.createBitmap(rowStride / pixelStride, h, Bitmap.Config.ARGB_8888)
                        full.copyPixelsFromBuffer(buf)
                        val bmp = if (full.width > w) Bitmap.createBitmap(full, 0, 0, w, h) else full
                        lastFrame = Bitmap.createScaledBitmap(bmp, w / 2, h / 2, true)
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
            active = true; frames = 0; uploadedFrames = 0; uploadSeq = 0; lastUploadMs = 0; relayStatus = relayConfigured()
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
    private fun uploadFrame(bmp: Bitmap) {
        if (uploadBusy) return
        val prefs = getSharedPreferences("family_safety", MODE_PRIVATE)
        val server = (prefs.getString("server", "") ?: "").trimEnd('/')
        val family = prefs.getString("family", "") ?: ""
        if (server.isBlank() || family.isBlank()) { relayStatus = relayConfigured(); return }
        uploadBusy = true
        val seq = ++uploadSeq
        val device = prefs.getString("device_id", "") ?: ""
        val name = prefs.getString("name", "Family member") ?: "Family member"
        thread {
            try {
                val targetW = 540
                val targetH = (bmp.height * targetW / bmp.width).coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 55, out)
                val body = JSONObject().apply {
                    put("family_code", family); put("device_id", device); put("name", name)
                    put("seq", seq); put("image_base64", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                }.toString()
                val c = URL("$server/api/frame.php").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 8000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
                val code = c.responseCode
                try { c.inputStream.bufferedReader().readText() } catch (_: Exception) {}
                c.disconnect()
                if (code in 200..299) { uploadedFrames++; relayStatus = "Live on family server — second phone can tap Watch Live." }
                else relayStatus = "Server rejected frame (HTTP $code). Check server URL / frame.php upload."
            } catch (e: Exception) {
                relayStatus = "Could not reach family server. Check internet + server URL."
            } finally { uploadBusy = false }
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
