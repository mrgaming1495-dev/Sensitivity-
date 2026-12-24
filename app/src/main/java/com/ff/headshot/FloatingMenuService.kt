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
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import com.ff.headshot.databinding.OverlayButtonBinding
import com.ff.headshot.databinding.OverlayMenuBinding

class FloatingMenuService : Service() {

    private lateinit var wm: WindowManager
    private var buttonView: View? = null
    private var menuView: View? = null
    private var triggerView: TextView? = null
    private var menuVisible = false

    private lateinit var btnBinding: OverlayButtonBinding
    private var lastTriggerTime = 0L
    private var triggerLocked = false

    // গোল বাটনের সাইজ (dp)
    private var triggerSizeDp = 72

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
    }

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
                CHANNEL_ID, "FF Headshot Panel", NotificationManager.IMPORTANCE_LOW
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
            @Suppress("DEPRECATION") Notification.Builder(this)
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

    private fun baseParams(w: Int, h: Int, alphaVal: Float = 0.78f): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            w, h, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            alpha = alphaVal
        }
    }

    private fun attachTouchListenerRecursive(view: View, listener: View.OnTouchListener) {
        view.setOnTouchListener(listener)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                child.isClickable = false
                child.isFocusable = false
                attachTouchListenerRecursive(child, listener)
            }
        }
    }

    private fun createFloatingButton() {
        btnBinding = OverlayButtonBinding.inflate(LayoutInflater.from(this))
        buttonView = btnBinding.root

        val params = baseParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 160
            y = 480
        }

        var initX = 0
        var initY = 0
        var rawX = 0f
        var rawY = 0f
        var moved = false
        var downTime = 0L
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        val listener = View.OnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    rawX = ev.rawX
                    rawY = ev.rawY
                    moved = false
                    downTime = SystemClock.uptimeMillis()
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
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleMenuSafe()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    val dur = SystemClock.uptimeMillis() - downTime
                    if (!moved && dur < 300L) toggleMenuSafe()
                    true
                }
                else -> true
            }
        }

        attachTouchListenerRecursive(buttonView!!, listener)
        safeAddView(buttonView, params)
    }

    private fun toggleMenuSafe() {
        try {
            if (menuVisible) hideMenu() else showMenu()
        } catch (e: Exception) {
            Log.e(TAG, "toggleMenu error: ${e.message}")
            Toast.makeText(this, "Menu error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showMenu() {
        if (menuVisible) return
        menuVisible = true

        val mb = OverlayMenuBinding.inflate(LayoutInflater.from(this))
        menuView = mb.root

        val params = baseParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            0.95f
        ).apply { gravity = Gravity.CENTER }

        val initial = HeadshotService.isHeadshotEnabled
        mb.switchHeadshot.isChecked = initial
        mb.tvHeadshotStatus.text = if (initial) "ON" else "OFF"
        mb.tvHeadshotStatus.setTextColor(
            if (initial) Color.parseColor("#00FF88") else Color.parseColor("#FF4444")
        )

        mb.switchHeadshot.setOnCheckedChangeListener { _, checked ->
            HeadshotService.updateHeadshotEnabled(checked)
            sendBroadcast(Intent(HeadshotService.ACTION_TOGGLE).apply {
                putExtra(HeadshotService.EXTRA_ENABLED, checked)
                setPackage(packageName)
            })
            mb.tvHeadshotStatus.text = if (checked) "ON" else "OFF"
            mb.tvHeadshotStatus.setTextColor(
                if (checked) Color.parseColor("#00FF88") else Color.parseColor("#FF4444")
            )
            if (checked) {
                showTriggerButton()
                Toast.makeText(this, "Headshot ON — বাটনটি ড্র্যাগ করে বসান", Toast.LENGTH_SHORT).show()
            } else {
                hideTriggerButton()
            }
        }

        mb.btnCloseMenu.setOnClickListener { hideMenu() }

        if (initial) showTriggerButton()

        safeAddView(menuView, params)
        Toast.makeText(this, "Mod Menu Opened", Toast.LENGTH_SHORT).show()
    }

    private fun hideMenu() {
        menuView?.let { safeRemoveView(it) }
        menuView = null
        menuVisible = false
    }

    // ── গোল (Circular) Draggable HS FIRE Trigger ─────────────────────────────

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun showTriggerButton() {
        if (triggerView != null) return

        val sizePx = dp(triggerSizeDp)

        val tv = TextView(this).apply {
            text = if (triggerLocked) "🔒\nHS" else "🎯\nHS"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CCFF5722"))
                setStroke(4, Color.parseColor("#FFFF9800"))
            }
        }

        val params = baseParams(sizePx, sizePx).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 420
            y = 1050
        }

        var initX = 0
        var initY = 0
        var rawX = 0f
        var rawY = 0f
        var moved = false
        var downTime = 0L
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        tv.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    rawX = ev.rawX
                    rawY = ev.rawY
                    moved = false
                    downTime = SystemClock.uptimeMillis()
                    view.alpha = 0.6f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!triggerLocked) {
                        val dx = (ev.rawX - rawX).toInt()
                        val dy = (ev.rawY - rawY).toInt()
                        if (!moved && (dx * dx + dy * dy) > touchSlop * touchSlop) {
                            moved = true
                        }
                        if (moved) {
                            params.x = initX + dx
                            params.y = initY + dy
                            safeUpdateViewLayout(view, params)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.alpha = 1.0f
                    if (!moved) fireHeadshotFromCenter()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 1.0f
                    val dur = SystemClock.uptimeMillis() - downTime
                    if (!moved && dur < 300L) fireHeadshotFromCenter()
                    true
                }
                else -> true
            }
        }

        // Long press = Lock/Unlock
        tv.setOnLongClickListener {
            triggerLocked = !triggerLocked
            tv.text = if (triggerLocked) "🔒\nHS" else "🎯\nHS"
            Toast.makeText(
                this,
                if (triggerLocked) "Trigger Locked 🔒" else "Trigger Unlocked 🔓",
                Toast.LENGTH_SHORT
            ).show()
            true
        }

        triggerView = tv
        safeAddView(tv, params)
    }

    // মেনু থেকে সাইজ পরিবর্তন করার ফাংশন (দরকার হলে মেনুতে বাটন যোগ করা যাবে)
    fun resizeTrigger(deltaDp: Int) {
        triggerSizeDp = (triggerSizeDp + deltaDp).coerceIn(48, 120)
        val v = triggerView ?: return
        val sizePx = dp(triggerSizeDp)
        v.layoutParams = (v.layoutParams as WindowManager.LayoutParams).apply {
            width = sizePx
            height = sizePx
        }
        safeUpdateViewLayout(v, v.layoutParams as WindowManager.LayoutParams)
        Toast.makeText(this, "Size: ${triggerSizeDp}dp", Toast.LENGTH_SHORT).show()
    }

    private fun hideTriggerButton() {
        triggerView?.let { safeRemoveView(it) }
        triggerView = null
    }

    private fun fireHeadshotFromCenter() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTriggerTime < 60L) return
        lastTriggerTime = now

        val dm = resources.displayMetrics
        val centerX = dm.widthPixels / 2f
        val centerY = dm.heightPixels / 2f

        if (HeadshotService.instance == null) {
            Toast.makeText(this, "Accessibility Service চালু করুন!", Toast.LENGTH_SHORT).show()
            return
        }
        if (!HeadshotService.isHeadshotEnabled) {
            Toast.makeText(this, "HEADSHOT ONLY টগল ON করুন!", Toast.LENGTH_SHORT).show()
            return
        }
        if (!ShizukuHelper.isRunning() || !ShizukuHelper.hasPermission()) {
            Toast.makeText(this, "Shizuku Running/Permission নেই!", Toast.LENGTH_SHORT).show()
            return
        }

        Toast.makeText(this, "Firing HS at ($centerX, $centerY)", Toast.LENGTH_SHORT).show()
        HeadshotService.injectFromExternal(centerX, centerY)
    }

    private fun safeAddView(view: View?, params: WindowManager.LayoutParams) {
        if (view == null) return
        try {
            wm.addView(view, params)
        } catch (e: Exception) {
            Log.e(TAG, "addView error: ${e.message}")
            Toast.makeText(this, "Overlay Error: ${e.message}", Toast.LENGTH_SHORT).show()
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
        } catch (_: Exception) {}
    }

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
