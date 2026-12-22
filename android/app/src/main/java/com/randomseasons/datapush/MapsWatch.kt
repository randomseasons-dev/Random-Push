package com.randomseasons.datapush

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.io.File

/**
 * Maps to watch: reads the directions in the Google Maps navigation notification and posts them as a
 * normal text notification, which the watch's own phone app forwards. Everything stays on the phone.
 * While the switch is off the listener is unbound, so Android doesn't wake it at all.
 */
class MapsWatch : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val plan = TurnPlan()
    private var navKey = ""
    private var iconHash = 0
    private var tripSaved = 0L
    private var iconWord = ""
    private var iconJunction = false
    private val ended = Runnable { navKey = ""; tripSaved = 0; plan.reset(); setTrip(this, 0); Notif.clearMaps(this) }

    override fun onListenerConnected() {
        if (!isOn(this)) { try { requestUnbind() } catch (_: Exception) {}; return }
        connected = true
        // restarted during a trip: its first message was already left out
        if (System.currentTimeMillis() - prefs(this).getLong("trip", 0) < 3_600_000) plan.resume()
        try {
            activeNotifications?.forEach { onNotificationPosted(it) }
            if (navKey.isEmpty()) { plan.reset(); setTrip(this, 0) }
        } catch (_: Exception) {}
    }

    override fun onListenerDisconnected() { connected = false }

    override fun onDestroy() {
        connected = false
        main.removeCallbacks(ended)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != MAPS || !isOn(this)) return
        try { handle(sbn) } catch (e: Exception) { lastSeen = "Could not read the Maps notification: $e" }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != MAPS || sbn.key != navKey) return
        // Maps sometimes takes it down and puts it back: only a longer absence is the end of the trip
        main.removeCallbacks(ended)
        main.postDelayed(ended, 10_000)
    }

    private fun handle(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (!sbn.isOngoing) return
        val x = n.extras
        fun s(k: String) = TurnPlan.clean(x.getCharSequence(k)?.toString())
        val title = s(Notification.EXTRA_TITLE)
        val text = s(Notification.EXTRA_TEXT)
        val big = s(Notification.EXTRA_BIG_TEXT)
        val sub = s(Notification.EXTRA_SUB_TEXT)
        val nav = n.category == Notification.CATEGORY_NAVIGATION
        val dist = TurnPlan.distance(title).ifEmpty { if (nav) TurnPlan.distance(text) else "" }
        if (dist.isEmpty() && !nav) return // e.g. location sharing
        navKey = sbn.key
        main.removeCallbacks(ended)

        val arrow = arrowPicture(n)
        val pixels = IntArray(SIZE * SIZE)
        arrow?.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        val hash = pixels.contentHashCode()
        if (hash != iconHash) { iconHash = hash; 
            iconWord = if (arrow == null) "" else TurnArrow.read(pixels, SIZE, SIZE)
            iconJunction = arrow != null && TurnArrow.hasSideRoad(pixels, SIZE, SIZE)
        }
        lastSeen = "Title: $title\nText: $text\nLong text: $big\nTop line: $sub\nArrow: " +
            (if (arrow == null) "no picture" else iconWord.ifEmpty { "not recognised" }) +
            "\nFields: " + x.keySet().sorted().joinToString { it.removePrefix("android.") }

        val m = TurnPlan.meters(dist)
        if (m < 0) return // "Rerouting…", arrived

        // street: the title without the distance (some versions put it there) or the text
        val rest = title.replace(dist, "").trim(' ', '-', '–', '·', ':', ',')
        val street = text.ifEmpty { rest }
        // going straight is only worth a message at an intersection: Maps says so, or draws the other road faded
        val junction = listOf(rest, text, big).firstOrNull { TurnPlan.straightAtJunction(it) }
        val said = junction ?: listOf(rest, text, big).firstOrNull { TurnPlan.saysWay(it) }
        val straight = said == null && (iconWord == TurnArrow.STRAIGHT && !iconJunction || iconWord.isEmpty() && TurnPlan.saysStraight("$rest $text"))
        val left = sequenceOf(sub, s(Notification.EXTRA_INFO_TEXT), s(Notification.EXTRA_SUMMARY_TEXT))
            .map { TurnPlan.distance(it) }.firstOrNull { it.isNotEmpty() } ?: ""
        val way = said ?: iconWord.ifEmpty { "turn, check phone" }
        val message = TurnPlan.message(dist, way, if (said != null && said.contains(street)) "" else street, left)

        val now = System.currentTimeMillis()
        if (now - tripSaved > 60_000) { tripSaved = now; setTrip(this, now) }
        if (!plan.due(said?.replace(dist, "") ?: iconWord, street, m, SystemClock.elapsedRealtime())) return
        if (straight || TurnPlan.hasCompass("$title $text $message")) return
        if (said == null && iconWord.isEmpty() && arrow != null) keepUnknown(arrow, hash)
        send(this, message)
    }

    private fun arrowPicture(n: Notification): Bitmap? {
        val icon = n.getLargeIcon() ?: run {
            @Suppress("DEPRECATION")
            when (val p = n.extras.get(Notification.EXTRA_LARGE_ICON)) {
                is Icon -> p
                is Bitmap -> Icon.createWithBitmap(p)
                else -> null
            }
        } ?: return null
        val d = try { icon.loadDrawable(this) } catch (_: Exception) { null } ?: return null
        val b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val w = maxOf(d.intrinsicWidth, 1); val h = maxOf(d.intrinsicHeight, 1)
        val k = SIZE / maxOf(w, h).toFloat()
        val dw = (w * k).toInt(); val dh = (h * k).toInt()
        d.setBounds((SIZE - dw) / 2, (SIZE - dh) / 2, (SIZE + dw) / 2, (SIZE + dh) / 2)
        d.isFilterBitmap = true
        d.draw(Canvas(b))
        return b
    }

    private fun keepUnknown(b: Bitmap, hash: Int) {
        val dir = unknownDir(this).apply { mkdirs() }
        val f = File(dir, "arrow ${Integer.toHexString(hash)}.png")
        if (f.exists() || (dir.list()?.size ?: 0) >= 60) return
        try { f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (_: Exception) {}
    }

    companion object {
        private const val MAPS = "com.google.android.apps.maps"
        private const val SIZE = 48
        @Volatile var connected = false
        @Volatile var lastSeen = ""
        @Volatile var lastSent = ""

        private fun prefs(ctx: Context) = ctx.getSharedPreferences("maps", Context.MODE_PRIVATE)
        fun isOn(ctx: Context) = prefs(ctx).getBoolean("on", false)
        fun isPlain(ctx: Context) = prefs(ctx).getBoolean("plain", false)
        fun setPlain(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("plain", v).apply()
        private fun setTrip(ctx: Context, t: Long) = prefs(ctx).edit().putLong("trip", t).apply()
        fun unknownDir(ctx: Context) = File(ctx.filesDir, "maps-arrows")

        private fun me(ctx: Context) = ComponentName(ctx, MapsWatch::class.java)

        fun allowed(ctx: Context): Boolean =
            (Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: "")
                .split(':').any { ComponentName.unflattenFromString(it) == me(ctx) }

        fun setOn(ctx: Context, v: Boolean) {
            prefs(ctx).edit().putBoolean("on", v).apply()
            if (v) bind(ctx) else {
                Notif.clearMaps(ctx)
                connected = false
                instanceUnbind(ctx)
            }
        }

        fun bind(ctx: Context) {
            if (isOn(ctx) && !connected && allowed(ctx)) try { requestRebind(me(ctx)) } catch (_: Exception) {}
        }

        private fun instanceUnbind(ctx: Context) {
            if (android.os.Build.VERSION.SDK_INT >= 34) try { requestUnbind(me(ctx)) } catch (_: Exception) {}
        }

        fun send(ctx: Context, message: String) {
            val t = if (isPlain(ctx)) TurnPlan.plain(message) else message
            lastSent = t
            Notif.maps(ctx, t)
        }
    }
}
