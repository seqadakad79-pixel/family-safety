package com.familysafety.app

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.MediaStore
import android.database.ContentObserver
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.WindowManager
import android.app.Dialog
import android.graphics.Matrix
import android.widget.*
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread

class MainActivity : Activity(), LocationListener {
    private val prefs by lazy { getSharedPreferences("family_safety", Context.MODE_PRIVATE) }
    private lateinit var statusText: TextView
    private lateinit var locationText: TextView
    private lateinit var membersText: TextView
    private lateinit var photoBox: LinearLayout
    private lateinit var nameInput: EditText
    private lateinit var familyInput: EditText
    private lateinit var serverInput: EditText
    private lateinit var sosInput: EditText
    private var lastLocation: Location? = null
    private var insideHome: Boolean? = null
    private lateinit var autoGalleryText: TextView
    private lateinit var screenText: TextView
    private lateinit var screenPreview: ImageView
    private var galleryObserver: ContentObserver? = null
    private lateinit var watchText: TextView
    private lateinit var watchPreview: ZoomImageView
    private lateinit var qualityText: TextView
    private var lastWatchBitmap: Bitmap? = null
    private var watchBytes = 0L
    private var watchFailures = 0
    private var watchDelayMs = 500L
    private var fullscreenImage: ZoomImageView? = null
    private var fullscreenText: TextView? = null
    private lateinit var remotePhotoBox: LinearLayout
    private var watching = false
    private var watchBusy = false
    private var lastWatchSeq = -1L
    private var lastWatchAt = 0L
    private val watchHandler = Handler(Looper.getMainLooper())
    private val watchRunnable = object : Runnable {
        override fun run() { if (watching) { pollLiveFrame(); watchHandler.postDelayed(this, watchDelayMs) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (prefs.getString("device_id", null) == null)
            prefs.edit().putString("device_id", UUID.randomUUID().toString().take(12)).apply()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        buildUi()
        refreshPhotos()
        updateBatteryLine()
    }

    override fun onResume() { super.onResume(); if (sharingOn()) startLocation(); updateBatteryLine(); scanNewPhotos(); updateAutoGalleryUi(); updateScreenUi() }
    override fun onPause() { super.onPause(); stopLocation(); stopWatching() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(18).toFloat(); setStroke(dp(1), Color.parseColor("#DCE7FF")) }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    }
    private fun title(t: String, s: Float = 17f) = TextView(this).apply { text = t; textSize = s; setTextColor(Color.parseColor("#0F172A")); typeface = Typeface.DEFAULT_BOLD }
    private fun body(t: String) = TextView(this).apply { text = t; textSize = 14f; setTextColor(Color.parseColor("#475569")); setPadding(0, dp(4), 0, 0) }
    private fun input(hint: String, value: String) = EditText(this).apply {
        this.hint = hint; setText(value); textSize = 15f; setSingleLine(true)
        background = GradientDrawable().apply { setColor(Color.parseColor("#F8FAFC")); cornerRadius = dp(12).toFloat(); setStroke(dp(1), Color.parseColor("#CBD5E1")) }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }
    private fun button(t: String, bg: String, fg: Int = Color.WHITE, click: () -> Unit) = Button(this).apply {
        text = t; textSize = 15f; setTextColor(fg); isAllCaps = false; typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { colors = intArrayOf(Color.parseColor(bg), Color.parseColor("#7C3AED")); orientation = GradientDrawable.Orientation.LEFT_RIGHT; cornerRadius = dp(14).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) }
        setOnClickListener { click() }
    }
    private fun row(a: View, b: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        a.layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f).apply { topMargin = dp(10); rightMargin = dp(6) }
        b.layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f).apply { topMargin = dp(10); leftMargin = dp(6) }
        addView(a); addView(b)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(20), dp(18), dp(24)); setBackgroundColor(Color.parseColor("#F4F8FF")) }
        root.addView(TextView(this).apply { text = "Family Safety"; textSize = 30f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor("#0F172A")) })
        root.addView(body("Share only what you choose. Pause or uninstall anytime."))
        statusText = body(""); root.addView(statusText)

        val setup = card(); setup.addView(title("Your family"))
        nameInput = input("Your name", prefs.getString("name", "") ?: "")
        familyInput = input("Family code (same on both phones)", prefs.getString("family", "") ?: "")
        serverInput = input("Family server URL (optional)", prefs.getString("server", "") ?: "")
        sosInput = input("SOS contact number", prefs.getString("sos", "") ?: "")
        setup.addView(nameInput); setup.addView(familyInput); setup.addView(serverInput); setup.addView(sosInput)
        setup.addView(button("Save", "#2563EB") { saveSetup(); toast("Saved") })
        setup.addView(body("Both people must agree. Use the same family code on both phones."))
        root.addView(setup)

        val screen = card(); screen.addView(title("★ Live View — share your screen"))
        screenText = body(""); screen.addView(screenText)
        screenPreview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(220)).apply { topMargin = dp(10) }
            scaleType = ImageView.ScaleType.CENTER_INSIDE; visibility = View.GONE
        }
        screen.addView(screenPreview)
        qualityText = body(""); screen.addView(qualityText)
        val qRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Low 360p" to "low", "Medium 540p" to "medium", "High 720p" to "high").forEach { (label, value) ->
            val b = button(label, "#2563EB") {
                prefs.edit().putString("live_quality", value).apply(); updateQualityUi()
                toast("Live quality: $label (auto-adjusts to your connection)")
            }
            b.layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { topMargin = dp(8); rightMargin = dp(4) }
            b.textSize = 13f; qRow.addView(b)
        }
        screen.addView(qRow)
        val battBtn = button("Battery Saver pause: ON", "#059669") {
            val on = !prefs.getBoolean("battery_saver_pause", true)
            prefs.edit().putBoolean("battery_saver_pause", on).apply(); updateQualityUi()
            toast(if (on) "Live view will pause in Battery Saver" else "Battery Saver pause off")
        }
        battBtn.id = 1005; screen.addView(battBtn)
        val screenBtn = button("Start live screen share", "#7C3AED") { startScreenShare() }
        screenBtn.id = 1003; screen.addView(screenBtn)
        screen.addView(body("You must tap Start and approve Android's screen dialog every session. It never starts by itself. A visible notification and Stop button stay on screen; pausing sharing also stops it."))
        root.addView(screen)

        val watch = card(); watch.addView(title("★ Watch Live View"))
        watchText = body("Watch the other phone's live screen share. They must tap Start and approve Android's dialog; you need the same server URL + family code and internet.")
        watch.addView(watchText)
        watchPreview = ZoomImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(420)).apply { topMargin = dp(10) }
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#0F172A"))
        }
        watch.addView(watchPreview)
        val watchBtn = button("Watch Live", "#059669") { toggleWatch() }
        watchBtn.id = 1004; watch.addView(watchBtn)
        watch.addView(button("Fullscreen  •  pinch to zoom", "#2563EB") { openFullscreen() })
        watch.addView(body("Adaptive quality up to 720p. Usually 1–3 seconds behind; speed depends on both phones' internet. Pinch the picture to zoom, drag to move. Screen stays on while watching."))
        root.addView(watch)


        val loc = card(); loc.addView(title("Live location"))
        locationText = body("Location sharing is OFF."); loc.addView(locationText)
        val shareBtn = button(if (sharingOn()) "Pause sharing" else "Turn sharing ON", "#059669") { toggleSharing() }
        shareBtn.id = 1001; loc.addView(shareBtn)
        loc.addView(row(button("Save Home place", "#2563EB") { saveHome() },
                        button("Family members", "#2563EB") { fetchMembers() }))
        membersText = body(""); loc.addView(membersText)
        root.addView(loc)

        val safe = card(); safe.addView(title("Safety"))
        safe.addView(row(button("I am safe", "#059669") { checkIn("safe") },
                         button("SOS", "#DC2626") { sos() }))
        safe.addView(body("SOS shares your location only when you tap it."))
        root.addView(safe)

        val photos = card(); photos.addView(title("Shared photos"))
        photos.addView(body("Only photos you pick are shared. Remove anytime."))
        photos.addView(button("Choose photos to share", "#2563EB") { pickPhotos() })
        photoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; photos.addView(photoBox)
        photos.addView(button("Share selected photos", "#059669") { sharePhotos() })
        photos.addView(button("Sync photos with family", "#7C3AED") { syncPhotos() })
        photos.addView(body("Sync uploads your shared photos to the family server and downloads family photos. Same server URL + family code on both phones."))
        remotePhotoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; photos.addView(remotePhotoBox)
        root.addView(photos)

        val auto = card(); auto.addView(title("Auto gallery share"))
        autoGalleryText = body(""); auto.addView(autoGalleryText)
        val autoBtn = button("Turn auto gallery ON", "#2563EB") { toggleAutoGallery() }
        autoBtn.id = 1002; auto.addView(autoBtn)
        auto.addView(button("Remove auto-shared photos", "#DC2626") { removeAutoShared() })
        auto.addView(body("Default OFF. Only if you turn it ON and allow photo access, new photos are added to the shared album. Pause or revoke anytime."))
        root.addView(auto)

        root.addView(TextView(this).apply {
            text = "Created by Ruhan  •  v1.3"; gravity = Gravity.CENTER; textSize = 13f
            setTextColor(Color.parseColor("#64748B")); setPadding(0, dp(20), 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(root) })
        updateStatus(); updateAutoGalleryUi(); updateScreenUi(); updateQualityUi(); registerGalleryObserver(); refreshRemotePhotos()
    }

    private fun sharingOn() = prefs.getBoolean("sharing", false)
    private fun saveSetup() {
        prefs.edit().putString("name", nameInput.text.toString().trim())
            .putString("family", familyInput.text.toString().trim())
            .putString("server", serverInput.text.toString().trim().trimEnd('/'))
            .putString("sos", sosInput.text.toString().trim()).apply()
    }
    private fun battery(): Int {
        val bm = getSystemService(BatteryManager::class.java)
        return bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    }
    private fun updateBatteryLine() { if (::statusText.isInitialized) updateStatus() }
    private fun updateStatus() {
        statusText.text = "Battery ${battery()}%  •  Sharing ${if (sharingOn()) "ON" else "OFF (paused)"}  •  Auto gallery ${if (autoGalleryOn()) "ON" else "OFF"}  •  Screen ${if (ScreenShareService.active) "LIVE" else "off"}"
        findViewById<Button>(1001)?.text = if (sharingOn()) "Pause sharing" else "Turn sharing ON"
        if (!sharingOn()) locationText.text = "Location sharing is OFF. Your location is not shared."
    }
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun toggleSharing() {
        saveSetup()
        if (sharingOn()) {
            prefs.edit().putBoolean("sharing", false).apply(); stopLocation(); if (ScreenShareService.active) ScreenShareService.stop(this); updateStatus(); updateScreenUi(); toast("Sharing paused — screen share stopped")
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 42)
            } else enableSharing()
        }
    }
    private fun enableSharing() {
        prefs.edit().putBoolean("sharing", true).apply(); updateStatus(); startLocation(); toast("Sharing ON — only while you keep it on")
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 43) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) enableAutoGallery()
            else { toast("Photo permission not granted. Auto gallery stays OFF."); updateAutoGalleryUi() }
        }
        if (requestCode == 42) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) enableSharing()
            else toast("Location permission not granted. Sharing stays OFF.")
        }
    }
    private fun startLocation() {
        if (!sharingOn()) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LocationManager::class.java) ?: return
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 15000L, 10f, this)
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 15000L, 10f, this)
            (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))?.let { onLocationChanged(it) }
        } catch (e: Exception) { locationText.text = "Location unavailable. Turn on phone Location." }
    }
    private fun stopLocation() { try { getSystemService(LocationManager::class.java)?.removeUpdates(this) } catch (_: Exception) {} }

    override fun onLocationChanged(loc: Location) {
        lastLocation = loc
        val time = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
        locationText.text = "Your location: %.5f, %.5f\nUpdated $time  •  Battery ${battery()}%%".format(loc.latitude, loc.longitude)
        checkHome(loc)
        postUpdate("ok")
    }
    @Deprecated("deprecated") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) { locationText.text = "Phone Location is OFF." }

    private fun saveHome() {
        val loc = lastLocation
        if (loc == null) { toast("Turn sharing ON first, wait for location"); return }
        prefs.edit().putFloat("home_lat", loc.latitude.toFloat()).putFloat("home_lng", loc.longitude.toFloat()).apply()
        insideHome = true; toast("Home place saved")
    }
    private fun checkHome(loc: Location) {
        if (!prefs.contains("home_lat")) return
        val home = Location("home").apply {
            latitude = prefs.getFloat("home_lat", 0f).toDouble(); longitude = prefs.getFloat("home_lng", 0f).toDouble()
        }
        val inside = loc.distanceTo(home) <= 150f
        if (insideHome != null && inside != insideHome) {
            notify(if (inside) "Arrived home" else "Left home", "Place alert from Family Safety")
            postUpdate(if (inside) "arrived_home" else "left_home")
        }
        insideHome = inside
    }
    private fun notify(t: String, m: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("safety", "Family Safety", NotificationManager.IMPORTANCE_DEFAULT))
        val n = android.app.Notification.Builder(this, "safety").setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle(t).setContentText(m).setAutoCancel(true).build()
        try { nm.notify((System.currentTimeMillis() % 100000).toInt(), n) } catch (_: Exception) {}
    }

    private fun checkIn(status: String) {
        saveSetup(); postUpdate(status); toast("Check-in sent: I am safe")
    }
    private fun sos() {
        saveSetup(); postUpdate("sos")
        val loc = lastLocation
        val map = if (loc != null) "https://maps.google.com/?q=${loc.latitude},${loc.longitude}" else "location unavailable"
        val text = "SOS — I need help. My location: $map"
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text)
        }, "Send SOS"))
    }

    private fun postUpdate(status: String) {
        val server = prefs.getString("server", "") ?: ""
        if (server.isBlank() || !sharingOn() && status == "ok") return
        val body = JSONObject().apply {
            put("family_code", prefs.getString("family", "")); put("device_id", prefs.getString("device_id", ""))
            put("name", prefs.getString("name", "Family member")); put("battery", battery()); put("status", status)
            lastLocation?.let { put("lat", it.latitude); put("lng", it.longitude) }
        }.toString()
        thread {
            try {
                val c = URL("$server/api/update.php").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10000; c.readTimeout = 10000
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
                c.inputStream.bufferedReader().readText(); c.disconnect()
            } catch (_: Exception) {}
        }
    }
    private fun fetchMembers() {
        saveSetup()
        val server = prefs.getString("server", "") ?: ""
        val family = prefs.getString("family", "") ?: ""
        if (server.isBlank() || family.isBlank()) {
            membersText.text = "Local mode: add a family server URL + family code to see family members. Your own sharing, SOS, check-in and photos work on this phone."
            return
        }
        membersText.text = "Loading family…"
        thread {
            try {
                val txt = URL("$server/api/members.php?family_code=${Uri.encode(family)}").readText()
                val arr = JSONObject(txt).optJSONArray("members")
                val sb = StringBuilder()
                if (arr != null) for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    sb.append("• ${m.optString("name")} — ${m.optString("status")} — battery ${m.optInt("battery")}%\n")
                    if (!m.isNull("lat")) sb.append("  https://maps.google.com/?q=${m.optDouble("lat")},${m.optDouble("lng")}\n")
                }
                runOnUiThread { membersText.text = if (sb.isEmpty()) "No family members yet." else sb.toString().trim() }
            } catch (e: Exception) { runOnUiThread { membersText.text = "Could not load family. Check server URL." } }
        }
    }

    private fun photoUris(): MutableList<String> =
        (prefs.getString("photos", "") ?: "").split("\n").filter { it.isNotBlank() }.toMutableList()
    private fun savePhotos(list: List<String>) = prefs.edit().putString("photos", list.joinToString("\n")).apply()

    private fun pickPhotos() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(i, 99)
    }
    @Deprecated("deprecated")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 98) {
            if (resultCode == RESULT_OK && data != null) {
                val svc = Intent(this, ScreenShareService::class.java).apply {
                    action = ScreenShareService.ACTION_START
                    putExtra("resultCode", resultCode); putExtra("data", data)
                }
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)
                postUpdate("screen_sharing")
                toast("Live screen share started — Stop anytime")
            } else toast("Screen share not started. Consent is needed every session.")
            updateScreenUi(); return
        }
        if (requestCode != 99 || resultCode != RESULT_OK || data == null) return
        val list = photoUris()
        val uris = mutableListOf<Uri>()
        data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
        data.data?.let { uris.add(it) }
        for (u in uris) {
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            if (!list.contains(u.toString())) list.add(u.toString())
        }
        savePhotos(list); refreshPhotos(); uploadPhotos(uris.map { it.toString() }); toast("${uris.size} photo(s) added to shared album")
    }
    private fun refreshPhotos() {
        if (!::photoBox.isInitialized) return
        photoBox.removeAllViews()
        val list = photoUris()
        if (list.isEmpty()) { photoBox.addView(body("No shared photos yet.")); return }
        for (s in list) {
            val uri = Uri.parse(s)
            val img = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(180)).apply { topMargin = dp(10) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                try { setImageURI(uri) } catch (_: Exception) {}
            }
            photoBox.addView(img)
            photoBox.addView(button("Remove this photo", "#DC2626") {
                val l = photoUris(); l.remove(s); savePhotos(l); deletePhotoFromServer(s); refreshPhotos(); toast("Photo removed — sharing revoked")
            })
        }
    }
    private fun sharePhotos() {
        val list = photoUris()
        if (list.isEmpty()) { toast("Choose photos first"); return }
        val uris = ArrayList(list.map { Uri.parse(it) })
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(i, "Share selected photos"))
    }

    // ---- Auto gallery share (consent toggle, default OFF) ----
    private fun autoGalleryOn() = prefs.getBoolean("auto_gallery", false)
    private fun photoPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    private fun toggleAutoGallery() {
        if (autoGalleryOn()) {
            prefs.edit().putBoolean("auto_gallery", false).apply()
            unregisterGalleryObserver(); updateAutoGalleryUi(); updateStatus()
            toast("Auto gallery paused — no new photos will be added")
        } else {
            if (checkSelfPermission(photoPermission()) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(photoPermission()), 43)
            else enableAutoGallery()
        }
    }
    private fun enableAutoGallery() {
        // Baseline = now: only photos taken after this moment auto-add.
        prefs.edit().putBoolean("auto_gallery", true)
            .putLong("auto_gallery_since", System.currentTimeMillis() / 1000).apply()
        registerGalleryObserver(); updateAutoGalleryUi(); updateStatus()
        toast("Auto gallery ON — new photos will be added to the shared album")
    }
    private fun registerGalleryObserver() {
        if (galleryObserver != null || !autoGalleryOn()) return
        galleryObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { scanNewPhotos() }
        }
        try { contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, galleryObserver!!) } catch (_: Exception) {}
    }
    private fun unregisterGalleryObserver() {
        try { galleryObserver?.let { contentResolver.unregisterContentObserver(it) } } catch (_: Exception) {}
        galleryObserver = null
    }
    private fun scanNewPhotos() {
        if (!autoGalleryOn()) return
        if (checkSelfPermission(photoPermission()) != PackageManager.PERMISSION_GRANTED) return
        registerGalleryObserver()
        val since = prefs.getLong("auto_gallery_since", 0L)
        thread {
            val found = mutableListOf<String>()
            try {
                contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Images.Media._ID),
                    "${MediaStore.Images.Media.DATE_ADDED} > ?", arrayOf(since.toString()),
                    "${MediaStore.Images.Media.DATE_ADDED} ASC"
                )?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        found.add(Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString()).toString())
                    }
                }
            } catch (_: Exception) {}
            if (found.isEmpty()) return@thread
            runOnUiThread {
                if (!autoGalleryOn()) return@runOnUiThread
                val list = photoUris()
                val autoList = (prefs.getString("auto_photos", "") ?: "").split("\n").filter { it.isNotBlank() }.toMutableList()
                var added = 0
                val addedUris = mutableListOf<String>()
                for (u in found) if (!list.contains(u)) { list.add(u); autoList.add(u); addedUris.add(u); added++ }
                if (added > 0) {
                    savePhotos(list)
                    prefs.edit().putString("auto_photos", autoList.joinToString("\n")).apply()
                    refreshPhotos(); updateAutoGalleryUi(); uploadPhotos(addedUris)
                    notify("Auto gallery share", "$added new photo(s) added to your shared album")
                }
            }
        }
    }
    private fun removeAutoShared() {
        val autoList = (prefs.getString("auto_photos", "") ?: "").split("\n").filter { it.isNotBlank() }
        if (autoList.isEmpty()) { toast("No auto-shared photos"); return }
        val list = photoUris(); list.removeAll(autoList.toSet()); savePhotos(list)
        autoList.forEach { deletePhotoFromServer(it) }
        prefs.edit().putString("auto_photos", "").apply()
        refreshPhotos(); updateAutoGalleryUi(); toast("Auto-shared photos removed — sharing revoked")
    }
    private fun updateAutoGalleryUi() {
        if (!::autoGalleryText.isInitialized) return
        val count = (prefs.getString("auto_photos", "") ?: "").split("\n").count { it.isNotBlank() }
        autoGalleryText.text = if (autoGalleryOn())
            "Auto gallery is ON — new photos auto-add to the shared album ($count auto-shared). Turn OFF anytime to pause."
        else "Auto gallery is OFF. Nothing is added automatically. ($count auto-shared earlier)"
        findViewById<Button>(1002)?.text = if (autoGalleryOn()) "Pause auto gallery" else "Turn auto gallery ON"
    }

    // ---- Live screen share (tap Start + Android consent every session) ----
    private fun startScreenShare() {
        saveSetup()
        if (ScreenShareService.active) { ScreenShareService.stop(this); postUpdate("screen_stopped"); updateScreenUi(); return }
        if (!Settings.canDrawOverlays(this)) {
            toast("Allow 'display over other apps' for the floating Stop button, then tap Start again")
            try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), 98)
    }
    private fun updateScreenUi() {
        if (!::screenText.isInitialized) return
        ScreenShareService.onStateChanged = { runOnUiThread { updateScreenUi(); updateStatus() } }
        val live = ScreenShareService.active
        screenText.text = if (live)
            "LIVE — your screen is being shared in this session only. Stop anytime from here, the notification, or the floating Stop button.\n${ScreenShareService.relayStatus}\nQuality ${ScreenShareService.qualityLabel} • %.1f fps • upload ${ScreenShareService.uploadKbps} kbps • ${ScreenShareService.uploadedFrames} frames • %.1f MB sent".format(ScreenShareService.effectiveFps, ScreenShareService.uploadedBytes / 1048576.0)
        else "Screen share is off. It starts only when you tap Start and approve Android's dialog. The second phone watches with Watch Live (same server + family code, internet needed)."
        findViewById<Button>(1003)?.text = if (live) "Stop live screen share" else "Start live screen share"
        val frame = ScreenShareService.lastFrame
        if (live && frame != null) { screenPreview.setImageBitmap(frame); screenPreview.visibility = View.VISIBLE }
        else screenPreview.visibility = View.GONE
    }
    // ---- Remote live viewer (poll family server frame relay) ----
    private fun toggleWatch() { if (watching) stopWatching() else startWatching() }
    private fun startWatching() {
        saveSetup()
        val server = prefs.getString("server", "") ?: ""
        val family = prefs.getString("family", "") ?: ""
        if (server.isBlank() || family.isBlank()) {
            watchText.text = "Add the family server URL + family code above (same on both phones), then tap Watch Live."
            toast("Server URL + family code needed to watch live"); return
        }
        watching = true; lastWatchSeq = -1L; watchBytes = 0; watchFailures = 0; watchDelayMs = 500L
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        findViewById<Button>(1004)?.text = "Stop watching"
        watchText.text = "Connecting… waiting for the other phone to start live screen share."
        watchHandler.removeCallbacks(watchRunnable); watchHandler.post(watchRunnable)
    }
    private fun stopWatching() {
        if (!watching) return
        watching = false; watchHandler.removeCallbacks(watchRunnable)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::watchPreview.isInitialized) watchPreview.visibility = View.GONE
        if (::watchText.isInitialized) watchText.text = "Watching stopped."
        findViewById<Button>(1004)?.text = "Watch Live"
    }
    private fun pollLiveFrame() {
        if (watchBusy) return
        val server = (prefs.getString("server", "") ?: "").trimEnd('/')
        val family = prefs.getString("family", "") ?: ""
        val device = prefs.getString("device_id", "") ?: ""
        if (server.isBlank() || family.isBlank()) { stopWatching(); return }
        watchBusy = true
        thread {
            try {
                val url = "$server/api/frame.php?family_code=${Uri.encode(family)}&exclude_device=${Uri.encode(device)}"
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                val txt = c.inputStream.bufferedReader().readText(); c.disconnect()
                val json = JSONObject(txt)
                runOnUiThread {
                    if (!watching) return@runOnUiThread
                    if (!json.optBoolean("active")) {
                        watchPreview.visibility = View.GONE
                        watchText.text = "No live screen now. The other phone must tap Start live screen share and approve Android's dialog."
                    } else {
                        val b64 = json.optString("image_base64")
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        watchBytes += txt.length; watchFailures = 0; watchDelayMs = 500L
                        if (bmp != null) {
                            lastWatchBitmap = bmp; watchPreview.setImageBitmap(bmp); watchPreview.visibility = View.VISIBLE
                            fullscreenImage?.setImageBitmap(bmp)
                        }
                        val seq = json.optLong("seq"); val now = System.currentTimeMillis()
                        var fps = ""
                        if (lastWatchSeq >= 0 && seq > lastWatchSeq && now > lastWatchAt) {
                            val f = (seq - lastWatchSeq) * 1000.0 / (now - lastWatchAt)
                            fps = " • %.1f fps".format(f)
                        }
                        lastWatchSeq = seq; lastWatchAt = now
                        val stats = "LIVE from ${json.optString("name", "Family member")} • ${json.optInt("age_sec")}s behind$fps • ${bmp?.width ?: 0}×${bmp?.height ?: 0} • ${bytes.size / 1024} KB/frame • %.1f MB received".format(watchBytes / 1048576.0)
                        watchText.text = stats; fullscreenText?.text = stats
                    }
                }
            } catch (e: Exception) {
                watchFailures++
                watchDelayMs = minOf(10000L, 500L shl minOf(watchFailures, 4))
                runOnUiThread { if (watching) {
                    val msg = "Connection lost — reconnecting automatically… (attempt $watchFailures, retry in ${watchDelayMs / 1000}s)"
                    watchText.text = msg; fullscreenText?.text = msg
                } }
            } finally { watchBusy = false }
        }
    }


    private fun updateQualityUi() {
        if (!::qualityText.isInitialized) return
        val q = when (prefs.getString("live_quality", "medium")) {
            "low" -> "Low 360p — least data"; "high" -> "High 720p — clearest, most data"; else -> "Medium 540p — balanced"
        }
        qualityText.text = "Live quality: $q. It auto-lowers if upload is slow and rises again when the connection improves."
        findViewById<Button>(1005)?.text = "Battery Saver pause: ${if (prefs.getBoolean("battery_saver_pause", true)) "ON" else "OFF"}"
    }
    private fun openFullscreen() {
        val bmp = lastWatchBitmap
        if (bmp == null) { toast("Tap Watch Live first — fullscreen opens when the live picture arrives"); return }
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val layout = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val img = ZoomImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            setImageBitmap(bmp)
        }
        val stats = TextView(this).apply {
            text = watchText.text; setTextColor(Color.WHITE); textSize = 13f
            setPadding(dp(14), dp(10), dp(14), dp(10)); setBackgroundColor(Color.parseColor("#AA000000"))
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.TOP)
        }
        val close = Button(this).apply {
            text = "✕ Close fullscreen"; isAllCaps = false
            layoutParams = FrameLayout.LayoutParams(-2, dp(52), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(24) }
            setOnClickListener { dialog.dismiss() }
        }
        layout.addView(img); layout.addView(stats); layout.addView(close)
        dialog.setContentView(layout)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        dialog.setOnDismissListener { fullscreenImage = null; fullscreenText = null }
        fullscreenImage = img; fullscreenText = stats
        dialog.show()
        toast("Pinch to zoom • drag to move")
    }
    // ---- Shared photo sync with family server ----
    private fun photoIdFor(uri: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
    private fun postJson(url: String, body: String): Boolean {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 15000
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            try { c.inputStream.bufferedReader().readText() } catch (_: Exception) {}
            c.disconnect(); code in 200..299
        } catch (_: Exception) { false }
    }
    private fun uploadPhotos(uris: List<String>) {
        val server = (prefs.getString("server", "") ?: "").trimEnd('/')
        val family = prefs.getString("family", "") ?: ""
        if (server.isBlank() || family.isBlank() || uris.isEmpty()) return
        val uploaded = (prefs.getString("uploaded_photo_ids", "") ?: "").split("\n").filter { it.isNotBlank() }.toMutableSet()
        val todo = uris.filter { !uploaded.contains(photoIdFor(it)) }
        if (todo.isEmpty()) return
        thread {
            var ok = 0
            for (u in todo) {
                try {
                    val bmp = decodeScaled(Uri.parse(u), 1280) ?: continue
                    val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, 75, out)
                    val body = JSONObject().apply {
                        put("family_code", family); put("device_id", prefs.getString("device_id", ""))
                        put("name", prefs.getString("name", "Family member")); put("photo_id", photoIdFor(u))
                        put("image_base64", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                    }.toString()
                    if (postJson("$server/api/photo.php", body)) { uploaded.add(photoIdFor(u)); ok++ }
                } catch (_: Exception) {}
            }
            prefs.edit().putString("uploaded_photo_ids", uploaded.joinToString("\n")).apply()
            if (ok > 0) runOnUiThread { toast("$ok photo(s) synced to family") }
        }
    }
    private fun deletePhotoFromServer(uri: String) {
        val server = (prefs.getString("server", "") ?: "").trimEnd('/')
        val family = prefs.getString("family", "") ?: ""
        val pid = photoIdFor(uri)
        val uploaded = (prefs.getString("uploaded_photo_ids", "") ?: "").split("\n").filter { it.isNotBlank() }.toMutableSet()
        uploaded.remove(pid); prefs.edit().putString("uploaded_photo_ids", uploaded.joinToString("\n")).apply()
        if (server.isBlank() || family.isBlank()) return
        val body = JSONObject().apply {
            put("family_code", family); put("device_id", prefs.getString("device_id", ""))
            put("photo_id", pid); put("action", "delete")
        }.toString()
        thread { postJson("$server/api/photo.php", body) }
    }
    private fun decodeScaled(uri: Uri, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        return if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
    }
    private fun remoteDir(): File = File(filesDir, "family_photos").apply { mkdirs() }
    private fun syncPhotos() {
        saveSetup()
        val server = (prefs.getString("server", "") ?: "").trimEnd('/')
        val family = prefs.getString("family", "") ?: ""
        if (server.isBlank() || family.isBlank()) { toast("Add family server URL + family code first"); return }
        toast("Syncing photos…")
        uploadPhotos(photoUris())
        thread {
            try {
                val txt = URL("$server/api/photo.php?family_code=${Uri.encode(family)}").readText()
                val arr = JSONObject(txt).optJSONArray("photos")
                val mine = prefs.getString("device_id", "") ?: ""
                val index = mutableListOf<String>()
                var downloaded = 0
                if (arr != null) for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    if (m.optString("device_id") == mine) continue
                    val id = m.optLong("id")
                    index.add("$id|${m.optString("name")}|${m.optString("created_at")}")
                    val file = File(remoteDir(), "$id.jpg")
                    if (!file.exists()) {
                        val one = URL("$server/api/photo.php?family_code=${Uri.encode(family)}&id=$id").readText()
                        val b64 = JSONObject(one).optJSONObject("photo")?.optString("image_base64") ?: ""
                        if (b64.isNotBlank()) { file.writeBytes(Base64.decode(b64, Base64.DEFAULT)); downloaded++ }
                    }
                }
                prefs.edit().putString("remote_photos", index.joinToString("\n")).apply()
                runOnUiThread { refreshRemotePhotos(); toast("Photo sync done — $downloaded new family photo(s)") }
            } catch (e: Exception) {
                runOnUiThread { toast("Photo sync failed. Check internet + server URL.") }
            }
        }
    }
    private fun refreshRemotePhotos() {
        if (!::remotePhotoBox.isInitialized) return
        remotePhotoBox.removeAllViews()
        val rows = (prefs.getString("remote_photos", "") ?: "").split("\n").filter { it.isNotBlank() }
        if (rows.isEmpty()) { remotePhotoBox.addView(body("No family photos downloaded yet. Tap Sync photos with family.")); return }
        remotePhotoBox.addView(title("Family photos", 15f))
        for (row in rows) {
            val parts = row.split("|"); val id = parts.getOrNull(0) ?: continue
            val file = File(remoteDir(), "$id.jpg"); if (!file.exists()) continue
            remotePhotoBox.addView(body("${parts.getOrNull(1) ?: "Family"} • ${parts.getOrNull(2) ?: ""}"))
            remotePhotoBox.addView(ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(220)).apply { topMargin = dp(6) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                try { setImageBitmap(BitmapFactory.decodeFile(file.absolutePath)) } catch (_: Exception) {}
            })
        }
    }

}

/** ImageView with pinch zoom + drag pan for the live viewer. */
class ZoomImageView(context: Context) : ImageView(context) {
    private val matrix = Matrix()
    private var scaleFactor = 1f
    private var lastX = 0f; private var lastY = 0f
    private val detector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            scaleFactor = (scaleFactor * d.scaleFactor).coerceIn(1f, 5f)
            applyMatrix(d.focusX, d.focusY); return true
        }
    })
    init { scaleType = ScaleType.MATRIX }
    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        if (scaleFactor <= 1.01f) post { fitToView() }
    }
    private fun fitToView() {
        val d = drawable ?: return
        if (width == 0 || height == 0 || d.intrinsicWidth == 0) return
        val s = minOf(width.toFloat() / d.intrinsicWidth, height.toFloat() / d.intrinsicHeight)
        matrix.reset(); matrix.postScale(s, s)
        matrix.postTranslate((width - d.intrinsicWidth * s) / 2f, (height - d.intrinsicHeight * s) / 2f)
        imageMatrix = matrix
    }
    private fun applyMatrix(fx: Float, fy: Float) {
        val d = drawable ?: return
        if (d.intrinsicWidth == 0) return
        val base = minOf(width.toFloat() / d.intrinsicWidth, height.toFloat() / d.intrinsicHeight)
        val s = base * scaleFactor
        matrix.reset(); matrix.postScale(s, s)
        matrix.postTranslate(fx - d.intrinsicWidth * s / 2f, fy - d.intrinsicHeight * s / 2f)
        imageMatrix = matrix
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        detector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> {
                if (!detector.isInProgress && scaleFactor > 1.01f) {
                    matrix.postTranslate(event.x - lastX, event.y - lastY); imageMatrix = matrix
                }
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
