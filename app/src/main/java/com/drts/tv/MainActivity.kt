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
        // долгий BACK уважает canExit: при открытом плеере/окне приложение не закрывается
        if (BackHub.canExit) { backLongFired = true; finish() } else backLongFired = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        BackHub.host = this
        setContent { TvApp() }
    }

    override fun onStop() {
        // уход в фон: отменяем и долгий BACK, и ожидание пары DOWN/UP
        h.removeCallbacks(backLong)
        backLongFired = false
        BackHub.holdAt = 0L
        backDownAt = 0L
        super.onStop()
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
                val downAt = backDownAt
                BackHub.holdAt = 0L
                h.removeCallbacks(backLong)
                backDownAt = 0L
                val fired = backLongFired
                backLongFired = false
                // UP без парного DOWN (был в другом окне) или отменённый (потеря фокуса) —
                // это не нажатие BACK, выходить нельзя
                if (downAt == 0L || event.isCanceled) return true
                val held = android.os.SystemClock.uptimeMillis() - downAt
                if (fired || held >= BackHub.HOLD_MS) {
                    if (!fired && BackHub.canExit) finish()
                } else if (!BackHub.shortBack()) {
                    if (BackHub.requestExit()) finish()
                }
                return true
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
