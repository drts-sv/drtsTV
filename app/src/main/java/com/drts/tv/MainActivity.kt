package com.drts.tv

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {
    private val h = Handler(Looper.getMainLooper())
    private var backDownAt = 0L
    private var backLongFired = false
    private val backLong = Runnable {
        backLongFired = true
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        BackHub.host = this
        setContent { TvApp() }
    }

    override fun onDestroy() {
        if (BackHub.host === this) BackHub.host = null
        super.onDestroy()
    }

    /** BACK целиком перехватываем: короткий — экрану, долгий (по удержанию, ещё до отпускания) — выход. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    backDownAt = android.os.SystemClock.uptimeMillis()
                    BackHub.holdAt = backDownAt
                    backLongFired = false
                    h.removeCallbacks(backLong)
                    h.postDelayed(backLong, BackHub.HOLD_MS)
                }
                return true
            }
            if (event.action == KeyEvent.ACTION_UP) {
                BackHub.holdAt = 0L
                h.removeCallbacks(backLong)
                val held = android.os.SystemClock.uptimeMillis() - backDownAt
                backDownAt = 0L
                if (backLongFired || held >= BackHub.HOLD_MS) {
                    if (!backLongFired) finish()
                } else if (!BackHub.shortBack()) {
                    if (BackHub.requestExit()) finish()
                }
                backLongFired = false
                return true
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
