package com.randomseasons.datapush

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * Popup inside the app. Phones often hide a notification's popup while its own app is on
 * screen, so items that were waiting when the app gets opened would arrive unnoticed.
 * Each item is one card at the top of the screen; several cards stack.
 * Main thread only.
 */
object Banner {
    private const val TAG = "dp-banners"
    private const val SHOW_MS = 8000L
    private const val MAX = 4
    private val main = Handler(Looper.getMainLooper())
    private var front = WeakReference<Activity>(null)

    /** The screen of this app the user is looking at, or null. */
    fun frontActivity(): Activity? = front.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun watch(ctx: Context) {
        (ctx.applicationContext as? Application)?.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { front = WeakReference(a) }
            override fun onActivityPaused(a: Activity) { if (front.get() === a) front = WeakReference(null) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    fun show(a: Activity, title: String, body: String, from: String, textItemId: String?) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d + 0.5f).toInt()

        val content = a.findViewById<FrameLayout>(android.R.id.content) ?: return
        val stack = content.findViewWithTag<LinearLayout>(TAG) ?: LinearLayout(a).apply {
            tag = TAG
            orientation = LinearLayout.VERTICAL
            elevation = 12 * d
            content.addView(this, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(10), dp(8), dp(10), 0) })
        }
        while (stack.childCount >= MAX) stack.removeViewAt(stack.childCount - 1)

        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            elevation = 6 * d
            background = GradientDrawable().apply {
                cornerRadius = 12 * d
                setColor(0xFF1D2129.toInt())
                setStroke(dp(2), 0xFF1F9D55.toInt())
            }
        }
        val close = Runnable { stack.removeView(card) }
        fun line(s: String, size: Float, color: Long, bold: Boolean, lines: Int) = TextView(a).apply {
            text = s; textSize = size; setTextColor(color.toInt()); maxLines = lines
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
        card.addView(line(from, 12f, 0xFF9AA3B5, false, 1))
        if (title.isNotEmpty()) card.addView(line(title, 15f, 0xFFFFFFFF, true, 2))
        if (body.isNotEmpty()) card.addView(line(body, 14f, 0xFFE6E9F0, false, 4))

        val text = textItemId?.let { id -> synchronized(Core.history) { Core.history.firstOrNull { it.id == id }?.text } }
        if (text != null) {
            fun action(label: String, run: () -> Unit) = Button(a, null, android.R.attr.borderlessButtonStyle).apply {
                this.text = label; isAllCaps = false; setTextColor(0xFF4FD1A5.toInt())
                minWidth = 0; minimumWidth = 0; minHeight = dp(36); minimumHeight = dp(36)
                setOnClickListener { run(); close.run() }
            }
            card.addView(LinearLayout(a).apply {
                gravity = Gravity.END
                addView(action("Copy") { Core.copyToClipboard(text) })
                Core.firstUrl(text)?.let { url -> addView(action("Open link") { HistoryActivity.openLink(a, url) }) }
            })
        }
        card.setOnClickListener {
            close.run()
            if (a !is HistoryActivity) a.startActivity(Intent(a, HistoryActivity::class.java))
        }
        stack.addView(card, 0, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        stack.visibility = View.VISIBLE
        main.postDelayed(close, SHOW_MS)
    }
}
