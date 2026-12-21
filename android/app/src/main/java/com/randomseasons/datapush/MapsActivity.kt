package com.randomseasons.datapush

import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Switches, setup steps and a live view of what Google Maps gives us. */
class MapsActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var steps: LinearLayout
    private lateinit var notifBtn: Button
    private lateinit var arrowsBtn: Button
    private lateinit var last: TextView
    private val tick = object : Runnable { override fun run() { refresh(); handler.postDelayed(this, 2000) } }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun tv(s: String, size: Float = 14f, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setPadding(0, dp(6), 0, dp(6))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun button(s: String, click: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { click() } }
    private fun open(vararg tries: Intent) {
        for (i in tries) try { startActivity(i); return } catch (_: Exception) {}
        Toast.makeText(this, "Not available on this device", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notif.channels(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(24)) }
        col.addView(tv("Shows Google Maps directions on your watch as text, for example:\n\n180 m: turn RIGHT, Đ. Đặng Thuỳ Trâm, 5.3 km left\n\n" +
            "One message per turn, again every 2 km, and a last one at 150 m. The first one of a trip is left out. No message means keep going straight."))
        col.addView(Switch(this).apply {
            text = "Maps to watch"; textSize = 17f; isChecked = MapsWatch.isOn(context); setPadding(0, dp(10), 0, dp(10))
            setOnCheckedChangeListener { _, v -> MapsWatch.setOn(context, v); refresh() }
        })
        col.addView(Switch(this).apply {
            text = "Plain letters (Đặng → Dang)"; isChecked = MapsWatch.isPlain(context); setPadding(0, dp(10), 0, dp(10))
            setOnCheckedChangeListener { _, v -> MapsWatch.setPlain(context, v) }
        })
        status = tv("", 14f, true)
        col.addView(status)

        steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        steps.addView(tv("Android has to let Random Push read notifications. It only looks at the ones from Google Maps, and nothing is sent to other devices.\n\n" +
            "1. Tap the first button and switch Random Push on.\n" +
            "2. If Android says the setting is restricted: tap the second button, open the ⋮ menu at the top right, choose \"Allow restricted settings\", then do step 1 again."))
        steps.addView(button("Allow notification access") {
            val all = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            if (Build.VERSION.SDK_INT >= 30) open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, MapsWatch::class.java).flattenToString()), all)
            else open(all)
        })
        steps.addView(button("Open Random Push app info") {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        col.addView(steps)

        notifBtn = button("Notifications are off - turn them on") {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        col.addView(notifBtn)
        col.addView(button("Send a test to the watch") { MapsWatch.send(this, "180 m: turn RIGHT, Đ. Đặng Thuỳ Trâm, 5.3 km left"); refresh() })
        col.addView(tv("Your watch's phone app (COROS) must be allowed to show Random Push notifications.", 12f).apply { alpha = 0.7f })

        arrowsBtn = button("") {
            // staged on the main screen like any shared file, so it can be pushed to the PC
            val files = ArrayList<Uri>()
            MapsWatch.unknownDir(this).listFiles()?.forEach { files.add(Uri.fromFile(it)) }
            if (MapsWatch.lastSeen.isNotEmpty()) try {
                val f = File(cacheDir, "maps details.txt"); f.writeText(MapsWatch.lastSeen); files.add(Uri.fromFile(f))
            } catch (_: Exception) {}
            startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, files))
        }
        col.addView(arrowsBtn)
        last = tv("", 12f).apply { setTextIsSelectable(true) }
        col.addView(last)
        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }

    private fun refresh() {
        val on = MapsWatch.isOn(this)
        val ok = MapsWatch.allowed(this)
        if (on) MapsWatch.bind(this)
        status.text = when {
            !on -> "Off"
            !ok -> "Needs your permission - see below"
            MapsWatch.connected -> "● Ready - start navigation in Google Maps"
            else -> "Starting…  (if this stays, switch notification access off and on again)"
        }
        status.setTextColor(if (on && ok && MapsWatch.connected) 0xFF1F9D55.toInt() else if (on) 0xFFD97706.toInt() else 0xFF888888.toInt())
        steps.visibility = if (on && !ok) View.VISIBLE else View.GONE
        notifBtn.visibility = if ((getSystemService(NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()) View.GONE else View.VISIBLE
        val n = MapsWatch.unknownDir(this).list()?.size ?: 0
        arrowsBtn.visibility = if (n > 0) View.VISIBLE else View.GONE
        arrowsBtn.text = "$n arrow picture(s) not recognised - push them to the PC"
        val t = (if (MapsWatch.lastSent.isEmpty()) "" else "Last message:\n${MapsWatch.lastSent}\n\n") +
            (if (MapsWatch.lastSeen.isEmpty()) "" else "What Google Maps shows now:\n${MapsWatch.lastSeen}")
        if (last.text.toString() != t) last.text = t
    }
}
