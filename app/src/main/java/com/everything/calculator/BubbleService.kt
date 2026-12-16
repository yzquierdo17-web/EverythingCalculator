package com.everything.calculator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs

/** Draggable bubble over other apps. Tap it to open a compact calculator, tap again to hide it. */
class BubbleService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var bubble: ImageView
    private lateinit var bp: WindowManager.LayoutParams
    private lateinit var pp: WindowManager.LayoutParams
    private var panel: View? = null
    private var panelShown = false
    private var panelWeb: WebView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startInForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bubble = ImageView(this).apply {
            setImageResource(R.drawable.bubble)
            elevation = dp(6).toFloat()
            contentDescription = "Floating calculator"
        }
        bp = WindowManager.LayoutParams(
            dp(56), dp(56),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(220) }

        var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f; var moved = false
        bubble.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { startX = bp.x; startY = bp.y; touchX = e.rawX; touchY = e.rawY; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - touchX).toInt(); val dy = (e.rawY - touchY).toInt()
                    if (abs(dx) + abs(dy) > dp(6)) moved = true
                    if (moved) { bp.x = startX + dx; bp.y = startY + dy; wm.updateViewLayout(bubble, bp); placePanel() }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!moved) { v.performClick(); togglePanel() }; true }
                else -> false
            }
        }
        wm.addView(bubble, bp)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (panelShown) panel?.let { wm.removeView(it) }
        panelWeb?.destroy()
        panelWeb = null
        if (::bubble.isInitialized && bubble.isAttachedToWindow) wm.removeView(bubble)
        super.onDestroy()
    }

    private fun togglePanel() {
        if (panelShown) {
            panel?.let { wm.removeView(it) }
            panelShown = false
            return
        }
        panel?.let {
            placePanel()
            wm.addView(it, pp)
            panelShown = true
            return
        }
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val loader = MainActivity.assetLoader(this)
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    loader.shouldInterceptRequest(request.url)
            }
            loadUrl(MainActivity.BASE + "?mini#scientific")
        }
        panelWeb = web
        val frame = FrameLayout(this).apply {
            background = GradientDrawable().apply { setColor(if (night) 0xFF141517.toInt() else 0xFFE9EAEC.toInt()); cornerRadius = dp(20).toFloat() }
            clipToOutline = true
            elevation = dp(12).toFloat()
            addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        val m = resources.displayMetrics
        pp = WindowManager.LayoutParams(
            minOf(dp(340), m.widthPixels - dp(16)), minOf(dp(560), m.heightPixels - dp(96)),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Not focusable: the app underneath keeps its keyboard and back button. The mini page uses its own keypad.
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        panel = frame
        placePanel()
        wm.addView(frame, pp)
        panelShown = true
    }

    private fun placePanel() {
        val p = panel ?: return
        if (!::pp.isInitialized) return
        val m = resources.displayMetrics
        pp.x = (bp.x + dp(64)).coerceAtMost(m.widthPixels - pp.width).coerceAtLeast(0)
        pp.y = bp.y.coerceAtMost(m.heightPixels - pp.height - dp(48)).coerceAtLeast(0)
        if (panelShown && p.isAttachedToWindow) wm.updateViewLayout(p, pp)
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Floating calculator", NotificationManager.IMPORTANCE_MIN))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, BubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Floating calculator is on")
            .setContentText("Tap to turn it off")
            .setContentIntent(stop)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val CHANNEL = "bubble"
        const val ACTION_STOP = "com.everything.calculator.STOP_BUBBLE"
    }
}
