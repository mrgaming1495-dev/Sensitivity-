package com.ff.headshot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import com.ff.headshot.databinding.OverlayButtonBinding
import com.ff.headshot.databinding.OverlayMenuBinding

class FloatingMenuService : Service() {

    private lateinit var wm: WindowManager
    private var buttonView: View? = null
    private var menuView: View? = null
    private var triggerView: View? = null
    private var menuVisible = false

    private lateinit var btnBinding: OverlayButtonBinding

    private var lastTriggerTime = 0L

    companion object {
        private const val TAG = "FloatingMenuService"
        const val NOTIF_ID = 1001
        const val CHANNEL_ID = "ffheadshot_channel"

        @Volatile
        var isRunning = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        isRunning = true
        startForegroundWithNotification()
        createFloatingButton()

        // Shizuku পারমিশন না থাকলে রিকোয়েস্ট করে নাও
        if (ShizukuHelper.isRunning() && !ShizukuHelper.hasPermission()) {
            ShizukuHelper.requestPermission()
        }
    }

    /**
     * Android 12+ টাচ ব্লক এড়াতে alpha <= 0.8f রাখা হয় এবং TYPE_APPLICATION_OVERLAY ব্যবহার করা হয়।
     * TYPE_ACCESSIBILITY_OVERLAY শুধু AccessibilityService থেকে যোগ করা যায়।
     */
    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun startForegroundWithNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val chan = NotificationChannel(
                CHANNEL_ID,
                "FF Headshot Panel",
                NotificationManager.IMPORTANCE_LOW
            ).also {
                it.setSound(null, null)
                it.enableLights(false)
                it.enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(chan)
        }

        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setContentTitle("FF Headshot Panel")
            .setContentText("Panel active — tap FF button in game")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .build()

        try {
            startForeground(NOTIF_ID, notif)
        } catch (e: Exception) {
            Log.e(TAG, "startForeground error: ${e.message}")
        }
    }

    private fun baseParams(w: Int, h: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            w,
            h,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            // Android 12+ (API 31+) MaximumObscuringOpacityForTouch = 0.8f
            // alpha <= 0.8f হলে নিচের গেমে টাচ ব্লক হয় না
            alpha = 0.79f
        }
    }

    // ── Floating FF Trigger Button ───────────────────────────────────────────

    private fun createFloatingButton() {
        btnBinding = OverlayButtonBinding.inflate(LayoutInflater.from(this))
        buttonView = btnBinding.root

        val params = baseParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 320
        }

        var initX = 0
        var initY = 0
        var rawX = 0f
        var rawY = 0f
        var moved = false
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        buttonView!!.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    rawX = ev.rawX
                    rawY = ev.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - rawX).toInt()
                    val dy = (ev.rawY - rawY).toInt()
                    if (!moved && (dx * dx + dy * dy) > touchSlop * touchSlop) {
                        moved = true
                    }
                    if (moved) {
                        params.x = initX + dx
                        params.y = initY + dy
                        safeUpdateViewLayout(buttonView, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!moved && ev.actionMasked == MotionEvent.ACTION_UP) {
                        if (menuVisible) hideMenu() else showMenu()
                    }
                    true // আগে false ছিল — এটাই টাচ না কাজ করার মূল কারণ
                }
                else -> true
            }
        }

        safeAddView(buttonView, params)
    }

    // ── Mod Menu ─────────────────────────────────────────────────────────────

    private fun showMenu() {
        if (menuVisible) return
        menuVisible = true

        val mb = OverlayMenuBinding.inflate(LayoutInflater.from(this))
        menuView = mb.root

        val params = baseParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER }

        val initial = HeadshotService.isHeadshotEnabled
        mb.switchHeadshot.isChecked = initial
        mb.tvHeadshotStatus.text = if (initial) "ON" else "OFF"
        mb.tvHeadshotStatus.setTextColor(
            if (initial) Color.parseColor("#00FF88") else Color.parseColor("#FF4444")
        )

        mb.switchHeadshot.setOnCheckedChangeListener { _, checked ->
            HeadshotService.setHeadshotEnabled(checked)
            // ব্রডকাস্টও পাঠাই যাতে যেকোনো অবস্থায় AccessibilityService আপডেট পায়
            sendBroadcast(Intent(HeadshotService.ACTION_TOGGLE).apply {
                putExtra(HeadshotService.EXTRA_ENABLED, checked)
                setPackage(packageName)
            })

            mb.tvHeadshotStatus.text = if (checked) "ON" else "OFF"
            mb.tvHeadshotStatus.setTextColor(
                if (checked) Color.parseColor("#00FF88") else Color.parseColor("#FF4444")
            )

            // টগল ON করলে ফায়ার ট্রিগার বাটন দেখাব, OFF করলে সরিয়ে দেব
            if (checked) {
                showTriggerButton()
            } else {
                hideTriggerButton()
            }
        }

        mb.btnCloseMenu.setOnClickListener { hideMenu() }

        // মেনু খোলার সময় যদি আগে থেকেই টগল ON থাকে, ট্রিগার দেখাই
        if (initial) showTriggerButton()

        safeAddView(menuView, params)
    }

    private fun hideMenu() {
        menuView?.let { safeRemoveView(it) }
        menuView = null
        menuVisible = false
    }

    // ── Draggable "🎯 HS FIRE" Trigger Button (কোনো XML লাগবে না) ───────────

    private fun showTriggerButton() {
        if (triggerView != null) return

        val tv = TextView(this).apply {
            text = "🎯 HS FIRE"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(28, 18, 28, 18)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 40f
                setColor(Color.parseColor("#CCFF5722"))
                setStroke(4, Color.parseColor("#FFFF9800"))
            }
        }

        val params = baseParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 520
            y = 1100
        }

        var initX = 0
        var initY = 0
        var rawX = 0f
        var rawY = 0f
        var moved = false
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        tv.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    rawX = ev.rawX
                    rawY = ev.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - rawX).toInt()
                    val dy = (ev.rawY - rawY).toInt()
                    if (!moved && (dx * dx + dy * dy) > touchSlop * touchSlop) {
                        moved = true
                    }
                    if (moved) {
                        params.x = initX + dx
                        params.y = initY + dy
                        safeUpdateViewLayout(tv, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!moved && ev.actionMasked == MotionEvent.ACTION_UP) {
                        fireHeadshotFromCenter()
                    }
                    true
                }
                else -> true
            }
        }

        triggerView = tv
        safeAddView(tv, params)
    }

    private fun hideTriggerButton() {
        triggerView?.let { safeRemoveView(it) }
        triggerView = null
    }

    /**
     * ট্রিগার চাপলে স্ক্রিনের কেন্দ্রবিন্দু ধরে (যেখানে ক্রসহেয়ার/এম থাকে)
     * HeadshotService-এ ট্যাপ ইনজেক্ট করে। HEAD_OFFSET_PX (-120) স্বয়ংক্রিয়ভাবে
     * HeadshotService-এর ভেতরে যোগ হবে।
     */
    private fun fireHeadshotFromCenter() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTriggerTime < 60L) return
        lastTriggerTime = now

        val dm = resources.displayMetrics
        val centerX = dm.widthPixels / 2f
        val centerY = dm.heightPixels / 2f

        val svc = HeadshotService.instance
        if (svc != null) {
            svc.injectHeadshotGesture(centerX, centerY)
        } else {
            Log.w(TAG, "HeadshotService.instance null — Accessibility চালু আছে?")
        }
    }

    // ── Safe WindowManager helpers ───────────────────────────────────────────

    private fun safeAddView(view: View?, params: WindowManager.LayoutParams) {
        if (view == null) return
        try {
            wm.addView(view, params)
        } catch (e: Exception) {
            Log.e(TAG, "addView error: ${e.message}")
        }
    }

    private fun safeUpdateViewLayout(view: View?, params: WindowManager.LayoutParams) {
        if (view == null) return
        try {
            wm.updateViewLayout(view, params)
        } catch (e: Exception) {
            Log.e(TAG, "updateViewLayout error: ${e.message}")
        }
    }

    private fun safeRemoveView(view: View) {
        try {
            wm.removeView(view)
        } catch (_: Exception) {
        }
    }

    // ── Lifecycle ────────────────────────────────────────────────────────────

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        super.onDestroy()
        hideMenu()
        hideTriggerButton()
        buttonView?.let { safeRemoveView(it) }
        buttonView = null
        isRunning = false
        Log.d(TAG, "FloatingMenuService destroyed")
    }
}
