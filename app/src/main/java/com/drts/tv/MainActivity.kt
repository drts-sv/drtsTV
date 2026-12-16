package com.drts.tv

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {
    private var backDownAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { TvApp() }
    }

    /** BACK целиком перехватываем: короткий — экрану, долгий — выход из приложения. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) backDownAt = SystemClock.uptimeMillis()
                else if (event.repeatCount >= 2) { finish(); return true }
                return true
            }
            if (event.action == KeyEvent.ACTION_UP) {
                val held = SystemClock.uptimeMillis() - backDownAt
                backDownAt = 0L
                if (held >= BackHub.HOLD_MS) {
                    finish()
                } else if (!BackHub.shortBack()) {
                    finish()
                }
                return true
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
