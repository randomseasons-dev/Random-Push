package com.randomseasons.datapush

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

object Notif {
    private const val CH_SERVICE = "service"
    // silent channel: the ping is played by Alert so it can be switched off and also works on TV
    const val CH_INCOMING = "incoming2"
    private const val CH_QUIET = "incoming_quiet"
    private const val CH_MAPS = "maps"
    const val ID_SERVICE = 1
    private const val ID_INCOMING = 2
    private const val ID_PAIR = 3
    private const val ID_MAPS = 4
    private var mapsTag = 0

    private fun nm(ctx: Context) = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun channels(ctx: Context) {
        nm(ctx).createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Running in background", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Keeps Random Push ready to receive"
                setShowBadge(false)
            })
        nm(ctx).deleteNotificationChannel("incoming")
        nm(ctx).createNotificationChannel(
            NotificationChannel(CH_INCOMING, "Received data", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Files and text pushed from your other devices"
                setSound(null, null)
                enableVibration(true)
            })
        nm(ctx).createNotificationChannel(
            NotificationChannel(CH_QUIET, "Received while the app is open", NotificationManager.IMPORTANCE_LOW).apply {
                description = "The app shows its own popup then, so this one stays silent"
            })
    }

    private fun mapsChannel(ctx: Context) = nm(ctx).createNotificationChannel(
        // normal importance (watch apps may skip silent ones), but no sound, buzz or popup on the phone
        NotificationChannel(CH_MAPS, "Maps to watch", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Google Maps directions for your watch"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        })

    /** Each direction is a new notification: watches often ignore updates of an old one. */
    fun maps(ctx: Context, text: String) {
        mapsChannel(ctx)
        val old = "maps$mapsTag"
        mapsTag = 1 - mapsTag
        val n = Notification.Builder(ctx, CH_MAPS)
            .setSmallIcon(R.drawable.ic_stat)
            .setSubText("Maps")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(activity(ctx, MapsActivity::class.java, 15))
            .setAutoCancel(true)
            .build()
        try { nm(ctx).cancel(old, ID_MAPS); nm(ctx).notify("maps$mapsTag", ID_MAPS, n) } catch (_: SecurityException) {}
    }

    fun clearMaps(ctx: Context) { for (i in 0..1) nm(ctx).cancel("maps$i", ID_MAPS) }

    private fun activity(ctx: Context, cls: Class<*>, req: Int) = PendingIntent.getActivity(
        ctx, req, Intent(ctx, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun service(ctx: Context): Notification =
        Notification.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Random Push is ready to receive")
            .setContentText("Tap to push files or text")
            .setContentIntent(activity(ctx, MainActivity::class.java, 10))
            .setOngoing(true)
            .build()

    fun incoming(ctx: Context, key: String, title: String, body: String, from: String, textItemId: String?, quiet: Boolean) {
        val b = Notification.Builder(ctx, if (quiet) CH_QUIET else CH_INCOMING)
            .setSmallIcon(R.drawable.ic_stat)
            .setSubText(from)
        if (title.isNotEmpty()) b.setContentTitle(title)
        if (body.isNotEmpty()) b.setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
        b
            .setContentIntent(activity(ctx, HistoryActivity::class.java, 11))
            .setAutoCancel(true)
        if (textItemId != null) {
            // own request code per item, else every Copy button would copy the newest text
            val pi = PendingIntent.getBroadcast(ctx, textItemId.hashCode(),
                Intent(ctx, CopyReceiver::class.java).putExtra("id", textItemId).putExtra("key", key),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(Notification.Action.Builder(null, "Copy", pi).build())
            val text = synchronized(Core.history) { Core.history.firstOrNull { it.id == textItemId }?.text } ?: ""
            Core.firstUrl(text)?.let { url ->
                val open = PendingIntent.getActivity(ctx, 14,
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.addAction(Notification.Action.Builder(null, "Open link", open).build())
            }
        }
        try { nm(ctx).notify(key, ID_INCOMING, b.build()) } catch (_: SecurityException) {}
    }

    fun pair(ctx: Context, name: String) {
        val n = Notification.Builder(ctx, CH_INCOMING)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Pairing request")
            .setContentText("$name wants to pair — tap to accept or decline")
            .setContentIntent(activity(ctx, MainActivity::class.java, 13))
            .setAutoCancel(true)
            .build()
        try { nm(ctx).notify(ID_PAIR, n) } catch (_: SecurityException) {}
    }

    fun clearIncoming(ctx: Context, key: String) = nm(ctx).cancel(key, ID_INCOMING)
    fun clearIncoming(ctx: Context) {
        nm(ctx).cancel(ID_INCOMING) // posted by versions before 1.8
        try { for (n in nm(ctx).activeNotifications) if (n.id == ID_INCOMING) nm(ctx).cancel(n.tag, n.id) } catch (_: Exception) {}
    }
    fun clearPair(ctx: Context) = nm(ctx).cancel(ID_PAIR)
}
