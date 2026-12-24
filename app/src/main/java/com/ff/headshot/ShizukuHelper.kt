package com.ff.headshot

import android.content.pm.PackageManager
import android.util.Log
import rikka.shizuku.Shizuku

object ShizukuHelper {

    private const val TAG = "ShizukuHelper"
    const val REQUEST_CODE = 101
    const val SHIZUKU_PERMISSION = "rikka.shizuku.permission.API_V23"

    /**
     * Shizuku service চলছে কি না চেক করে।
     */
    fun isRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        Log.e(TAG, "isRunning error: ${e.message}")
        false
    }

    /**
     * এই অ্যাপকে Shizuku পারমিশন দেওয়া আছে কি না চেক করে।
     */
    fun hasPermission(): Boolean = try {
        if (Shizuku.isPreV11()) {
            false
        } else {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }
    } catch (e: Exception) {
        Log.e(TAG, "hasPermission error: ${e.message}")
        false
    }

    /**
     * Shizuku পারমিশন রিকোয়েস্ট করে।
     */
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
     * নতুন Shizuku API-তে newProcess মেথড private হওয়ায় Reflection ব্যবহার করা হয়েছে।
     * Shizuku না থাকলে বা পারমিশন না থাকলে সাধারণ shell-এ fallback করে।
     */
    fun exec(cmd: String): String {
        return try {
            val process: Process = if (isRunning() && hasPermission()) {
                try {
                    val clazz = Class.forName("rikka.shizuku.Shizuku")
                    val method = clazz.getDeclaredMethod(
                        "newProcess",
                        Array<String>::class.java,
                        Array<String>::class.java,
                        String::class.java
                    )
                    method.isAccessible = true
                    method.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
                } catch (reflectErr: Exception) {
                    Log.e(TAG, "Reflection newProcess failed: ${reflectErr.message}")
                    Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
                }
            } else {
                Runtime.getRuntime().exec(arrayOf("sh", "-c", cmd))
            }

            val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val err = process.errorStream.bufferedReader().use { it.readText() }.trim()
            process.waitFor()

            val result = if (out.isNotEmpty()) out else err
            Log.d(TAG, "exec '$cmd' -> $result")
            result
        } catch (e: Exception) {
            Log.e(TAG, "exec error for '$cmd': ${e.message}")
            e.message ?: "error"
        }
    }

    /**
     * Shizuku-এর মাধ্যমে স্ক্রিনের (x, y) পয়েন্টে টাচ ট্যাপ ইনজেক্ট করে।
     * ব্যাকগ্রাউন্ড থ্রেডে চালানো হয় যাতে UI বা গেম ব্লক না হয়।
     */
    fun injectTap(x: Int, y: Int) {
        Thread {
            val result = exec("input tap $x $y")
            Log.d(TAG, "injectTap($x, $y) -> $result")
        }.start()
    }

    /**
     * Shizuku-এর মাধ্যমে সোয়াইপ জেসচার ইনজেক্ট করে।
     */
    fun injectSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 50) {
        Thread {
            val result = exec("input swipe $x1 $y1 $x2 $y2 $durationMs")
            Log.d(TAG, "injectSwipe($x1,$y1 -> $x2,$y2, ${durationMs}ms) -> $result")
        }.start()
    }
}
