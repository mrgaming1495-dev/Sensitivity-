package com.ff.headshot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * FF Headshot Panel - Accessibility Service
 *
 * Mechanism:
 * 1. Primary: Uses Shizuku privileged shell (`input tap x y`) via ShizukuHelper.
 *    This works reliably inside Free Fire (OpenGL/Vulkan surface).
 * 2. Fallback: Uses Accessibility `dispatchGesture()` if Shizuku is unavailable.
 *
 * Offset:
 * HEAD_OFFSET_PX = -120 is calibrated for 720p HD+ (720x1570) screens.
 */
class HeadshotService : AccessibilityService() {

    companion object {
        private const val TAG = "HeadshotService"

        const val ACTION_TOGGLE = "com.ff.headshot.TOGGLE_HEADSHOT"
        const val EXTRA_ENABLED = "enabled"

        const val FF_PKG_TH = "com.dts.freefireth"
        const val FF_PKG_MAX = "com.dts.freefiremax"

        @Volatile var isHeadshotEnabled = false
        @Volatile var isFreeFireActive = false
        @Volatile var instance: HeadshotService? = null

        // Pixels above the user's tap to inject the headshot tap
        // 720p HD+ (720x1570) -> -120
        // 1080p -> -145, 1440p -> -175
        private const val HEAD_OFFSET_PX = -120f

        // Slight X drift correction (center bias)
        private const val X_CORRECTION = 0f

        // Minimum time between two injections (ms) to prevent spam/lag
        private const val INJECT_COOLDOWN_MS = 50L

        /**
         * Call this from FloatingMenuService / overlay touch listener.
         */
        fun injectFromExternal(touchX: Float, touchY: Float) {
            instance?.injectHeadshotGesture(touchX, touchY)
        }

        fun setHeadshotEnabled(enabled: Boolean) {
            isHeadshotEnabled = enabled
            Log.d(TAG, "Headshot enabled = $enabled")
        }
    }

    private var lastInjectTime = 0L

    private val toggleReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == ACTION_TOGGLE) {
                isHeadshotEnabled = intent.getBooleanExtra(EXTRA_ENABLED, false)
                Log.d(TAG, "Toggle broadcast -> $isHeadshotEnabled")
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(toggleReceiver, IntentFilter(ACTION_TOGGLE), RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(toggleReceiver, IntentFilter(ACTION_TOGGLE))
        }
        Log.d(TAG, "HeadshotService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return

        if (pkg == FF_PKG_TH || pkg == FF_PKG_MAX) {
            isFreeFireActive = true
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Another app came to foreground
            if (!pkg.startsWith("com.dts.freefire")) {
                isFreeFireActive = false
            }
        }
    }

    /**
     * Inject a headshot tap at the head-corrected position.
     *
     * @param touchX X coordinate where the user tapped/fired
     * @param touchY Y coordinate where the user tapped/fired
     */
    fun injectHeadshotGesture(touchX: Float, touchY: Float) {
        if (!isHeadshotEnabled) return

        val now = SystemClock.uptimeMillis()
        if (now - lastInjectTime < INJECT_COOLDOWN_MS) return
        lastInjectTime = now

        val correctedX = touchX + X_CORRECTION
        val correctedY = (touchY + HEAD_OFFSET_PX).coerceAtLeast(0f)

        val xInt = correctedX.toInt().coerceAtLeast(0)
        val yInt = correctedY.toInt().coerceAtLeast(0)

        // 1) Primary: Shizuku privileged shell tap (works inside Free Fire)
        if (ShizukuHelper.isRunning() && ShizukuHelper.hasPermission()) {
            Log.d(TAG, "Injecting via Shizuku: tap($xInt, $yInt)")
            ShizukuHelper.injectTap(xInt, yInt)
            return
        }

        // 2) Fallback: Accessibility dispatchGesture
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Log.d(TAG, "Shizuku unavailable, fallback dispatchGesture($correctedX, $correctedY)")
            val path = Path().apply { moveTo(correctedX, correctedY) }

            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                .build()

            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Log.d(TAG, "dispatchGesture completed")
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.w(TAG, "dispatchGesture cancelled")
                }
            }, null)
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "Service interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(toggleReceiver)
        } catch (_: Exception) {
        }
        isHeadshotEnabled = false
        isFreeFireActive = false
        instance = null
        Log.d(TAG, "HeadshotService destroyed")
    }
}
