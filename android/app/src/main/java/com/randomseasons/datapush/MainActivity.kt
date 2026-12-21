package com.randomseasons.datapush

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val staged = ArrayList<Uri>()
    private var target = ""
    private var lastResult = ""
    private var pairDialog: AlertDialog? = null

    private lateinit var recvBtn: Button
    private lateinit var keyCard: LinearLayout
    private lateinit var keyEdit: EditText
    private lateinit var battCard: LinearLayout
    private lateinit var oemCard: LinearLayout
    private lateinit var stagedBox: LinearLayout
    private lateinit var textEdit: EditText
    private lateinit var devBox: LinearLayout
    private lateinit var foreignBox: LinearLayout
    private lateinit var scanBtn: Button
    private lateinit var progBar: ProgressBar
    private lateinit var progLabel: TextView
    private lateinit var pushBtn: Button
    private lateinit var clipBtn: Button
    private lateinit var footer: TextView
    private lateinit var recentBox: LinearLayout
    private var recentSig = ""
    private var askedNotif = false
    private lateinit var notifCard: LinearLayout

    private val listener: () -> Unit = { refresh() }
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 4000) }
    }

    // ---------------- small view helpers ----------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun tv(text: String, size: Float = 14f, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(text: String, click: () -> Unit) = Button(this).apply {
        this.text = text; isAllCaps = false; setOnClickListener { click() }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setStroke(dp(1), 0x55888888) }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
    }

    /** Visible focus for D-pad (TV) navigation. */
    private fun focusBg() = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(0x552F6FED) })
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(0x332F6FED) })
        addState(intArrayOf(), GradientDrawable().apply { setColor(0x00000000) })
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        for (v in views) addView(v)
    }

    private fun weight1(v: View) = v.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun fmtSize(n: Long): String = when {
        n < 1024 -> "$n B"
        n < 1048576 -> "%.1f KB".format(n / 1024.0)
        n < 1073741824 -> "%.1f MB".format(n / 1048576.0)
        else -> "%.2f GB".format(n / 1073741824.0)
    }

    private fun ago(ms: Long): String {
        if (ms == 0L) return "never seen"
        val s = (System.currentTimeMillis() - ms) / 1000
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60} min ago"
            s < 86400 -> "${s / 3600} h ago"
            else -> "${s / 86400} d ago"
        }
    }

    // ---------------- lifecycle ----------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PushService.start(this)
        Core.init(this)
        title = "Random Push " + appVersion()
        target = getPreferences(MODE_PRIVATE).getString("target", "") ?: ""
        buildUi()
        handleIntent(intent)
    }

    // asked once the screen is up: a request during startup can show a dialog that ignores taps
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || askedNotif) return
        askedNotif = true
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            handler.postDelayed({ if (!isFinishing) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }, 400)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        Core.listeners.add(listener)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        Core.listeners.remove(listener)
        handler.removeCallbacks(tick)
    }

    /** Things shared to Random Push from other apps are staged, ready to push. */
    private fun handleIntent(i: Intent?) {
        i ?: return
        when (i.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val u = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (u != null) addUris(listOf(u))
                else i.getStringExtra(Intent.EXTRA_TEXT)?.let { textEdit.setText(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { addUris(it) }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "History").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 2, 1, "Settings").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 4, 2, "Maps to watch").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(0, 3, 3, "Why was it stopped?").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> startActivity(Intent(this, HistoryActivity::class.java))
            2 -> showSettings()
            3 -> showStopReasons()
            4 -> startActivity(Intent(this, MapsActivity::class.java))
        }
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 7 || resultCode != RESULT_OK || data == null) return
        val list = ArrayList<Uri>()
        data.clipData?.let { c -> for (i in 0 until c.itemCount) list.add(c.getItemAt(i).uri) }
        if (list.isEmpty()) data.data?.let { list.add(it) }
        addUris(list)
    }

    // ---------------- UI ----------------

    private fun buildUi() {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(24))
        }

        recvBtn = button("") { startActivity(Intent(this, HistoryActivity::class.java)) }.apply {
            setTextColor(Color.WHITE); textSize = 16f
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(0xFF1F9D55.toInt()) }
            visibility = View.GONE
        }
        col.addView(recvBtn)

        keyCard = card().apply {
            addView(tv("Set the sync key", 16f, true))
            addView(tv("Open Random Push on your PC — the key is shown there (Settings). Type it here, or press Pair on the PC when this phone appears in its list."))
            keyEdit = EditText(context).apply { hint = "XXXX-XXXX-XXXX-XXXX"; isSingleLine = true; inputType = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS }
            addView(row(weight1(keyEdit), button("Save") {
                if (Crypto.norm(keyEdit.text.toString()).isEmpty()) toast("Type the key first")
                else Core.updateSettings(null, keyEdit.text.toString(), null, null, null, null, null)
            }))
        }
        col.addView(keyCard)

        notifCard = card().apply {
            addView(tv("Notifications are off, so you won't see when something arrives."))
            addView(button("Turn on notifications") {
                try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
                catch (e: Exception) { toast("Not available on this device") }
            })
            visibility = View.GONE
        }
        col.addView(notifCard)

        battCard = card().apply {
            addView(tv("To receive instantly while the screen is off, let Random Push run in the background (battery: Unrestricted). Locking it in recent apps is not enough. On Samsung also add it to \"Never sleeping apps\"; on Xiaomi/Oppo/Vivo turn on Autostart."))
            addView(button("Allow background running") {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                if (pm.isIgnoringBatteryOptimizations(packageName)) {
                    // already exempt but still restricted: the app's own settings page (Battery -> Unrestricted)
                    try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (e: Exception) { toast("Not available on this device") }
                    return@button
                }
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e2: Exception) { toast("Not available on this device") }
                }
            })
        }
        col.addView(battCard)

        // Honor / Huawei (MagicOS / EMUI) kill background apps unless "App launch" is set to manual
        oemCard = card().apply {
            addView(tv("Honor / Huawei: keep Random Push alive", 15f, true))
            addView(tv("This phone closes apps in the background even when locked in recents. In Settings > Apps > App launch, find Random Push and:\n" +
                "1. turn OFF \"Manage automatically\"\n2. turn ON Auto-launch, Secondary launch and Run in background\n" +
                "Also set Battery to Unrestricted (button above, if shown).", 13f))
            addView(row(
                button("Open App launch") { openOemLaunch() },
                button("Done") { getPreferences(MODE_PRIVATE).edit().putBoolean("oemDone", true).apply(); refresh() }
            ))
            visibility = View.GONE
        }
        col.addView(oemCard)

        // what to push
        val drop = card()
        drop.addView(tv("What to push", 16f, true))
        drop.addView(button("＋ Add files") {
            val open = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            val get = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            try {
                @Suppress("DEPRECATION") startActivityForResult(open, 7)
            } catch (e: Exception) {
                try {
                    @Suppress("DEPRECATION") startActivityForResult(get, 7)
                } catch (e2: Exception) {
                    toast("No file picker on this device — share files to Random Push from another app instead")
                }
            }
        })
        drop.addView(button("📋 Paste picture") { pasteClipboardPicture() })
        stagedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        drop.addView(stagedBox)
        textEdit = EditText(this).apply {
            hint = "…or type / paste text to push (sent together with the files). Pasting a picture attaches it as a JPG"
            minLines = 3; gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        // Ctrl+V / keyboard / long-press paste of a picture into the text box -> JPG attachment (Android 12+)
        if (Build.VERSION.SDK_INT >= 31) {
            textEdit.setOnReceiveContentListener(arrayOf("image/*"), object : android.view.OnReceiveContentListener {
                override fun onReceiveContent(view: View, payload: android.view.ContentInfo): android.view.ContentInfo? {
                    val clip = payload.clip
                    val uris = (0 until clip.itemCount).mapNotNull { i -> clip.getItemAt(i).uri }
                    if (uris.isEmpty()) return payload // plain text: normal paste
                    attachPictures(uris)
                    // let any text items in the same clip paste normally
                    val texts = (0 until clip.itemCount).map { i -> clip.getItemAt(i) }.filter { it.uri == null && it.text != null }
                    if (texts.isEmpty()) return null
                    val rest = android.content.ClipData(clip.description, texts[0])
                    for (t in texts.drop(1)) rest.addItem(t)
                    return android.view.ContentInfo.Builder(payload).setClip(rest).build()
                }
            })
        }
        drop.addView(textEdit)
        col.addView(drop)

        // targets
        val dev = card()
        scanBtn = button("Scan") { Lan.scan() }
        dev.addView(row(weight1(tv("Send to", 16f, true)), scanBtn, button("Add IP") { addIp() }))
        devBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dev.addView(devBox)
        foreignBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dev.addView(foreignBox)
        col.addView(dev)

        progBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        }
        col.addView(progBar)
        progLabel = tv("", 13f)
        col.addView(progLabel)
        pushBtn = button("PUSH") { push() }.apply {
            textSize = 18f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(0xFF2F6FED.toInt()) }
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f)
        }
        clipBtn = button("📋 Push clipboard") { pushClipboard() }.apply {
            textSize = 15f; setTextColor(0xFF2F6FED.toInt()); setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setStroke(dp(2), 0xFF2F6FED.toInt()) }
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(8) }
        }
        col.addView(row(pushBtn, clipBtn).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) } })
        recentBox = card().apply { visibility = View.GONE }
        col.addView(recentBox)
        footer = tv("", 12f).apply { alpha = 0.7f; setPadding(0, dp(12), 0, 0) }
        col.addView(footer)

        setContentView(ScrollView(this).apply { isFillViewport = true; addView(col) })
        renderStaged()
    }

    private fun isHonorHuawei(): Boolean {
        val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return "honor" in m || "huawei" in m
    }

    /** Honor/Huawei startup manager ("App launch"); falls back to this app's settings page. */
    private fun openOemLaunch() {
        val tries = listOf(
            ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        )
        for (c in tries) {
            try { startActivity(Intent().setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
        }
        try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))); toast("Open \"App launch\" from Settings > Apps") }
        catch (e: Exception) { toast("Not available on this device") }
    }

    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: Exception) { "" }

    /** "Paste picture" button: the picture (or copied screenshot) on the clipboard becomes a JPG attachment. */
    private fun pasteClipboardPicture() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = cm.primaryClip
        val uris = if (clip == null) emptyList() else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.filter { u ->
            (contentResolver.getType(u) ?: Core.mimeOf(u.lastPathSegment ?: "")).startsWith("image/")
        }
        if (uris.isEmpty()) return toast("No picture on the clipboard")
        attachPictures(uris)
    }

    private fun attachPictures(uris: List<Uri>) = toJpg(uris) { out ->
        if (out.isEmpty()) toast("Could not read the picture")
        else { addUris(out); toast(if (out.size > 1) "${out.size} pictures attached" else "Picture attached as JPG") }
    }

    /** "Push clipboard": sends the copied text or picture right away; the box is left alone. */
    private fun pushClipboard() {
        if (target.isEmpty()) return toast("Choose a device to send to")
        val to = target
        val clip = (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip
        val parts = if (clip == null) emptyList() else (0 until clip.itemCount).map { clip.getItemAt(it) }
        val uris = parts.mapNotNull { it.uri }.filter { it.scheme == "content" || it.scheme == "file" }
        if (uris.isEmpty()) {
            val text = parts.mapNotNull { (it.text ?: it.uri)?.toString() }.joinToString("\n")
            if (text.isBlank()) return toast("The clipboard is empty (no text or picture)")
            Core.startPush(to, emptyList(), text)?.let { toast(it) }
            return
        }
        val (pics, files) = uris.partition { (contentResolver.getType(it) ?: Core.mimeOf(it.lastPathSegment ?: "")).startsWith("image/") }
        clipBtn.isEnabled = false // until the picture is converted
        toJpg(pics) { out ->
            clipBtn.isEnabled = !Core.progress.active
            if (out.size < pics.size) toast("Could not read the copied picture")
            if (out.size + files.size > 0) Core.startPush(to, out + files, "")?.let { toast(it) }
        }
    }

    /** Converts pictures to JPG files in the app cache, then calls [done] on the main thread. */
    private fun toJpg(uris: List<Uri>, done: (List<Uri>) -> Unit) {
        thread {
            val out = ArrayList<Uri>()
            val dir = java.io.File(cacheDir, "pasted").apply { mkdirs() }
            // keep the folder small: drop pasted pictures older than 2 days
            dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 2 * 86400_000L) it.delete() }
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH-mm-ss", java.util.Locale.US).format(java.util.Date())
            for (u in uris) {
                try {
                    val bmp = contentResolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it) } ?: continue
                    val flat = android.graphics.Bitmap.createBitmap(bmp.width, bmp.height, android.graphics.Bitmap.Config.ARGB_8888)
                    android.graphics.Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(bmp, 0f, 0f, null) } // JPG has no transparency
                    var f = java.io.File(dir, "Screenshot $stamp.jpg")
                    var n = 2
                    while (f.exists()) { f = java.io.File(dir, "Screenshot $stamp ($n).jpg"); n++ }
                    f.outputStream().use { flat.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                    bmp.recycle(); flat.recycle()
                    out.add(Uri.fromFile(f))
                } catch (e: Throwable) {
                }
            }
            runOnUiThread { done(out) }
        }
    }

    private fun addUris(list: List<Uri>) {
        for (u in list) if (u !in staged) staged.add(u)
        renderStaged()
    }

    private fun renderStaged() {
        stagedBox.removeAllViews()
        for (u in staged.toList()) {
            val (name, size) = Core.nameAndSize(u)
            stagedBox.addView(row(
                weight1(tv("📄 $name" + if (size >= 0) "  ·  ${fmtSize(size)}" else "")),
                button("✕") { staged.remove(u); renderStaged() }.apply { minWidth = 0; minimumWidth = 0 }
            ))
        }
    }

    private fun push() {
        val text = textEdit.text.toString()
        if (staged.isEmpty() && text.isBlank()) return toast("Add files or type text first")
        if (target.isEmpty()) return toast("Choose a device to send to")
        lastResult = ""
        Core.startPush(target, staged.toList(), text, fromBox = true)?.let { toast(it) }
    }

    private fun addIp() {
        val e = EditText(this).apply { hint = "192.168.1.23"; inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this).setTitle("IP address of the other device").setView(e)
            .setPositiveButton("Add") { _, _ ->
                val ip = e.text.toString().trim()
                thread {
                    val err = Lan.probe(ip, 2500)
                    runOnUiThread { toast(err ?: "Added") }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun refresh() {
        val n = Core.unseen()
        recvBtn.visibility = if (n > 0) View.VISIBLE else View.GONE
        recvBtn.text = "📥 Received $n new — open"
        keyCard.visibility = if (Crypto.norm(Core.key).isEmpty()) View.VISIBLE else View.GONE
        val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        notifCard.visibility = if (nm.areNotificationsEnabled() || Alert.isTv(this)) View.GONE else View.VISIBLE
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val restricted = (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).isBackgroundRestricted
        battCard.visibility = if (pm.isIgnoringBatteryOptimizations(packageName) && !restricted) View.GONE else View.VISIBLE
        oemCard.visibility = if (isHonorHuawei() && !getPreferences(MODE_PRIVATE).getBoolean("oemDone", false)) View.VISIBLE else View.GONE

        // devices
        val peers = Core.sortedPeers()
        if (peers.none { it.id == target }) target = (peers.firstOrNull { it.lan || it.relay } ?: peers.firstOrNull())?.id ?: ""
        devBox.removeAllViews()
        if (peers.isEmpty()) devBox.addView(tv("No devices yet. Open Random Push on your PC on the same Wi-Fi, use the same sync key (or Pair), then tap Scan.").apply { alpha = 0.7f })
        for (p in peers) {
            val st = when {
                p.lan -> "● online · same network"
                p.relay -> "● online · via internet"
                else -> "○ offline (last seen ${ago(maxOf(p.lanSeen, p.relaySeen))}) · will try anyway"
            }
            val rb = RadioButton(this).apply { isChecked = p.id == target; isClickable = false }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv((if (p.platform == "android") "📱 " else "🖥️ ") + p.name.ifEmpty { p.id }, 15f, true))
                addView(tv(st + (p.addrs.firstOrNull()?.let { " · $it" } ?: ""), 12f).apply {
                    setTextColor(if (p.lan) 0xFF1F9D55.toInt() else if (p.relay) 0xFF2F6FED.toInt() else 0xFF888888.toInt())
                })
            }
            devBox.addView(row(rb, weight1(info)).apply {
                setPadding(dp(4), dp(6), dp(4), dp(6))
                isFocusable = true
                background = focusBg()
                setOnClickListener {
                    target = p.id
                    getPreferences(MODE_PRIVATE).edit().putString("target", target).apply()
                    refresh()
                }
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity).setMessage("Forget ${p.name}?")
                        .setPositiveButton("Forget") { _, _ -> Core.forgetPeer(p.id) }.setNegativeButton("Cancel", null).show()
                    true
                }
            })
        }
        foreignBox.removeAllViews()
        for (f in Core.foreignNow()) {
            foreignBox.addView(row(
                weight1(tv("Found ${f.name} (${f.addr}) — not paired" + if (f.hasKey) " (different key)" else "", 13f)),
                button("Pair") {
                    thread {
                        val err = Lan.sendPair(f.addr)
                        runOnUiThread { toast(err?.let { "Pair failed: $it" } ?: "Pair request sent — accept it on the other device") }
                    }
                }
            ))
        }
        scanBtn.text = if (Core.scanning) "Scanning…" else "Scan"
        scanBtn.isEnabled = !Core.scanning

        // progress
        val p = Core.progress
        pushBtn.isEnabled = !p.active
        pushBtn.alpha = if (p.active) 0.5f else 1f
        clipBtn.isEnabled = !p.active
        clipBtn.alpha = pushBtn.alpha
        progBar.visibility = if (p.active) View.VISIBLE else View.GONE
        if (p.active) {
            progBar.progress = if (p.total > 0) (1000 * p.done / p.total).toInt() else 0
            progLabel.setTextColor(0xFF888888.toInt())
            progLabel.text = "${p.label}  ${fmtSize(p.done)} / ${fmtSize(p.total)}"
        } else if (p.result.isNotEmpty()) {
            progLabel.setTextColor(if (p.ok) 0xFF1F9D55.toInt() else 0xFFD64545.toInt())
            progLabel.text = p.result
            if (p.result != lastResult) {
                lastResult = p.result
                if (p.ok && p.fromBox) { staged.clear(); textEdit.setText(""); renderStaged() }
            }
        }

        renderRecent()

        val ips = Lan.localIps()
        footer.text = "This phone: ${Core.deviceName} · ${if (ips.isEmpty()) "no Wi-Fi" else ips.joinToString(", ") + " : " + Core.httpPort}\nRelay: ${Core.relayStatus}"

        val req = Core.pairReq
        if (req != null && pairDialog?.isShowing != true) {
            pairDialog = AlertDialog.Builder(this).setTitle("Pairing request")
                .setMessage("\"${req.optString("name", "A device")}\" wants to pair with this phone. Accepting replaces this phone's sync key with theirs.")
                .setPositiveButton("Accept") { _, _ -> Core.answerPair(true); toast("Paired") }
                .setNegativeButton("Decline") { _, _ -> Core.answerPair(false) }
                .setCancelable(false).show()
        }
    }

    /** The 5 newest items, sent and received together; the full list stays in History. */
    private fun renderRecent() {
        val items = synchronized(Core.history) { Core.history.take(5) }
        val today = android.text.format.DateUtils.formatDateTime(this, System.currentTimeMillis(), android.text.format.DateUtils.FORMAT_NUMERIC_DATE)
        val sig = today + items.joinToString { it.id + it.ok + it.uri }
        if (sig == recentSig) return
        recentSig = sig
        recentBox.removeAllViews()
        recentBox.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        if (items.isEmpty()) return
        recentBox.addView(row(
            weight1(tv("Recent", 16f, true)),
            button("All") { startActivity(Intent(this, HistoryActivity::class.java).putExtra("tab", items[0].dir)) }
        ))
        for (h in items) {
            val sent = h.dir == "out"
            val isText = h.kind == "text"
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(tv((if (sent) "↑ " else "↓ ") + (if (isText) h.text.trim().take(300) else "📄 ${h.name}"), 14f).apply {
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val flags = if (android.text.format.DateUtils.isToday(h.time)) android.text.format.DateUtils.FORMAT_SHOW_TIME
                else android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_ALL
            info.addView(tv((if (sent) "to " else "from ") + h.peer + " · " + android.text.format.DateUtils.formatDateTime(this, h.time, flags) +
                (if (isText) "" else " · ${fmtSize(h.size)}") + (if (h.ok) "" else " · failed: ${h.error}"), 12f).apply {
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                if (h.ok) alpha = 0.7f else setTextColor(0xFFD64545.toInt())
            })
            val line = row(weight1(info)).apply { setPadding(0, dp(4), 0, dp(4)) }
            fun act(label: String, run: () -> Unit) = line.addView(button(label, run).apply { minWidth = 0; minimumWidth = 0 })
            if (isText) {
                act("Copy") { Core.copyToClipboard(h.text); toast("Copied") }
                Core.firstUrl(h.text)?.let { url -> act("Open link") { HistoryActivity.openLink(this, url) } }
            } else if (!sent && h.ok && h.uri.isNotEmpty()) {
                act("Open") { HistoryActivity.openItem(this, h) }
                act("Share") { HistoryActivity.shareItem(this, h) }
            }
            recentBox.addView(line)
        }
    }

    /** Android's own record of why the app was ended the last times (Android 11+). */
    private fun showStopReasons() {
        val text = if (Build.VERSION.SDK_INT < 30) "Needs Android 11 or newer." else try {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val list = am.getHistoricalProcessExitReasons(packageName, 0, 15)
            val df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
            if (list.isEmpty()) "No stops recorded yet." else list.joinToString("\n\n") { e ->
                val why = when (e.reason) {
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory (system needed RAM)"
                    android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "Stopped by user / Force stop / phone cleaner"
                    android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "Stopped by user"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "Killed by the system (signal ${e.status}) - usually the phone's battery manager"
                    android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Too much background battery/CPU use"
                    android.app.ApplicationExitInfo.REASON_OTHER -> "Killed by the system (other)"
                    android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "A system part it depends on stopped"
                    android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "A permission was changed"
                    android.app.ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "App updated"
                    android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crashed (app bug)"
                    android.app.ApplicationExitInfo.REASON_ANR -> "Not responding (app bug)"
                    android.app.ApplicationExitInfo.REASON_FREEZER -> "Frozen by the system"
                    android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "Exited by itself"
                    else -> "Other (code ${e.reason})"
                }
                df.format(java.util.Date(e.timestamp)) + " - " + why + (e.description?.let { "\n   ($it)" } ?: "")
            }
        } catch (e: Exception) { "Not available: ${e.message}" }
        AlertDialog.Builder(this).setTitle("Why was Random Push stopped?").setMessage(text)
            .setPositiveButton("Copy") { _, _ -> Core.copyToClipboard(text); toast("Copied") }
            .setNegativeButton("Close", null).show()
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val name = EditText(this).apply { setText(Core.deviceName); isSingleLine = true }
        val key = EditText(this).apply { setText(Core.key); isSingleLine = true; inputType = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS }
        val relay = CheckBox(this).apply { text = "Use the internet relay when devices can't reach each other directly (end-to-end encrypted)"; isChecked = Core.relayEnabled }
        val server = EditText(this).apply { setText(Core.relayServer); isSingleLine = true; hint = "https://ntfy.sh" }
        val max = EditText(this).apply { setText(Core.relayMaxMb.toString()); inputType = InputType.TYPE_CLASS_NUMBER }
        val copy = CheckBox(this).apply { text = "Copy received text to the clipboard automatically"; isChecked = Core.autoCopy }
        val wifi = CheckBox(this).apply { text = "Keep Wi-Fi awake while the screen is off (faster receiving)"; isChecked = Core.keepWifi }
        val sound = CheckBox(this).apply { text = "Play a ping sound when something arrives"; isChecked = Core.soundOn }
        val popup = CheckBox(this).apply { text = "Show a popup when something arrives (app open, TV, or notifications off)"; isChecked = Core.popupOn }
        box.addView(tv("This device's name")); box.addView(name)
        box.addView(tv("Sync key (same key on every device)"))
        box.addView(row(weight1(key),
            button("Copy") { Core.copyToClipboard(key.text.toString()); toast("Key copied") },
            button("New") { key.setText(Crypto.newKey()) }))
        box.addView(copy); box.addView(sound); box.addView(popup)
        if (!Settings.canDrawOverlays(this)) box.addView(button("Allow popups over other apps") {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                toast("This device has no setting for it — popups will show as short messages instead")
            }
        })
        box.addView(wifi); box.addView(relay)
        box.addView(tv("Relay server (ntfy)")); box.addView(server)
        box.addView(tv("Max file size via relay (MB)")); box.addView(max)
        box.addView(tv("Received files are saved in Download/Random Push.\nPorts: TCP ${Core.httpPort}, UDP ${Core.UDP_PORT} · id ${Core.deviceId}", 12f).apply { alpha = 0.7f; setPadding(0, dp(10), 0, 0) })
        AlertDialog.Builder(this).setTitle("Settings").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                Core.updateSettings(name.text.toString(), key.text.toString(), relay.isChecked, server.text.toString(),
                    max.text.toString().toLongOrNull(), copy.isChecked, wifi.isChecked, sound.isChecked, popup.isChecked)
                refresh()
            }
            .setNegativeButton("Cancel", null).show()
    }
}
