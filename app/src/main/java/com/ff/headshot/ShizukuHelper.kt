package com.ff.headshot

import android.content.pm.PackageManager
import android.util.Log
import rikka.shizuku.Shizuku

object ShizukuHelper {

    private const val TAG = "ShizukuHelper"
    const val REQUEST_CODE = 101
    const val SHIZUKU_PERMISSION = "rikka.shizuku.permission.API_V23"

    fun isRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        false
    }

    fun hasPermission(): Boolean = try {
        if (Shizuku.isPreV11()) {
            false
        } else {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }
    } catch (e: Exception) {
        false
    }

    fun requestPermission() {
        try {
            if (!Shizuku.isPreV11()) {
                Shizuku.requestPermission(REQUEST_CODE)
            }
        } catch (e: Exception) {
            Log.e(TAG, "requestPermission error: ${e.message}")
        }
    }

    /**
     * Shizuku-এর privileged shell (UID 2000) দিয়ে কমান্ড চালায়।
     * Shizuku না থাকলে সাধারণ shell-এ fallback করে (তবে input tap তখন কাজ করবে না)।
     */
    fun exec(cmd: String): String {
        return try {
            val process = if (isRunning() && hasPermission()) {
                Shizuku.newProcess(arrayOf("sh", "-c", cmd), null, null)
            } else {
                Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
            }
            val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val err = process.errorStream.bufferedReader().use { it.readText() }.trim()
            process.waitFor()
            if (out.isNotEmpty()) out else err
        } catch (e: Exception) {
            Log.e(TAG, "exec error for '$cmd': ${e.message}")
            e.message ?: "error"
        }
    }

    /**
     * Shizuku-এর মাধ্যমে টাচ ট্যাপ ইনজেক্ট করে।
     * ব্যাকগ্রাউন্ড থ্রেডে চালানো হয় যাতে UI/AccessibilityService ব্লক না হয়।
     */
    fun injectTap(x: Int, y: Int) {
        Thread {
            val result = exec("input tap $x $y")
            Log.d(TAG, "injectTap($x, $y) -> $result")
        }.start()
    }

    /**
     * Shizuku-এর মাধ্যমে সোয়াইপ ইনজেক্ট করে।
     */
    fun injectSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 50) {
        Thread {
            val result = exec("input swipe $x1 $y1 $x2 $y2 $durationMs")
            Log.d(TAG, "injectSwipe($x1,$y1 -> $x2,$y2, $durationMs ms) -> $result")
        }.start()
    }
}
