package com.familysafety.app

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import android.widget.*
import org.json.JSONObject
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
    override fun onPause() { super.onPause(); stopLocation() }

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
        root.addView(photos)

        val auto = card(); auto.addView(title("Auto gallery share"))
        autoGalleryText = body(""); auto.addView(autoGalleryText)
        val autoBtn = button("Turn auto gallery ON", "#2563EB") { toggleAutoGallery() }
        autoBtn.id = 1002; auto.addView(autoBtn)
        auto.addView(button("Remove auto-shared photos", "#DC2626") { removeAutoShared() })
        auto.addView(body("Default OFF. Only if you turn it ON and allow photo access, new photos are added to the shared album. Pause or revoke anytime."))
        root.addView(auto)

        val screen = card(); screen.addView(title("Live screen share"))
        screenText = body(""); screen.addView(screenText)
        screenPreview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(220)).apply { topMargin = dp(10) }
            scaleType = ImageView.ScaleType.CENTER_INSIDE; visibility = View.GONE
        }
        screen.addView(screenPreview)
        val screenBtn = button("Start live screen share", "#7C3AED") { startScreenShare() }
        screenBtn.id = 1003; screen.addView(screenBtn)
        screen.addView(body("You must tap Start and approve Android's screen dialog every session. It never starts by itself. A visible notification and Stop button stay on screen; pausing sharing also stops it."))
        root.addView(screen)

        root.addView(TextView(this).apply {
            text = "Created by Ruhan  •  v1.1"; gravity = Gravity.CENTER; textSize = 13f
            setTextColor(Color.parseColor("#64748B")); setPadding(0, dp(20), 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(root) })
        updateStatus(); updateAutoGalleryUi(); updateScreenUi(); registerGalleryObserver()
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
        savePhotos(list); refreshPhotos(); toast("${uris.size} photo(s) added to shared album")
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
                val l = photoUris(); l.remove(s); savePhotos(l); refreshPhotos(); toast("Photo removed — sharing revoked")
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
                for (u in found) if (!list.contains(u)) { list.add(u); autoList.add(u); added++ }
                if (added > 0) {
                    savePhotos(list)
                    prefs.edit().putString("auto_photos", autoList.joinToString("\n")).apply()
                    refreshPhotos(); updateAutoGalleryUi()
                    notify("Auto gallery share", "$added new photo(s) added to your shared album")
                }
            }
        }
    }
    private fun removeAutoShared() {
        val autoList = (prefs.getString("auto_photos", "") ?: "").split("\n").filter { it.isNotBlank() }
        if (autoList.isEmpty()) { toast("No auto-shared photos"); return }
        val list = photoUris(); list.removeAll(autoList.toSet()); savePhotos(list)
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
            "LIVE — your screen is being shared in this session only. Stop anytime from here, the notification, or the floating Stop button."
        else "Screen share is off. It starts only when you tap Start and approve Android's dialog."
        findViewById<Button>(1003)?.text = if (live) "Stop live screen share" else "Start live screen share"
        val frame = ScreenShareService.lastFrame
        if (live && frame != null) { screenPreview.setImageBitmap(frame); screenPreview.visibility = View.VISIBLE }
        else screenPreview.visibility = View.GONE
    }
}
