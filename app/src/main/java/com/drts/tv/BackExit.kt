package com.drts.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue

/**
 * Центральный узел обработки короткого BACK.
 * MainActivity перехватывает все события BACK: короткое нажатие уходит активному экрану
 * через shortBack(), долгое удержание (>= HOLD_MS или повторы клавиши) закрывает приложение.
 * Экраны кладут сюда свои обработчики (верхний в стеке — активный).
 */
object BackHub {
    const val HOLD_MS = 2400L

    /** Момент начала удержания BACK (uptimeMillis); 0 — не удерживают. Для кольца-прогресса выхода. */
    var holdAt by mutableLongStateOf(0L)

    /** Можно ли сейчас выйти долгим BACK (нет открытых окон плеера) — от этого зависит кольцо выхода. */
    var canExit by androidx.compose.runtime.mutableStateOf(false)
    private val stack = ArrayList<() -> Unit>()

    @Synchronized
    fun push(handler: () -> Unit): () -> Unit {
        stack.add(handler)
        return handler
    }

    @Synchronized
    fun remove(token: () -> Unit) {
        stack.remove(token)
    }

    /** Текущая Activity — чтобы закрыть приложение по второму короткому BACK. */
    @Volatile
    var host: android.app.Activity? = null

    fun exitApp() { host?.finish() }

    /** Окно, в которое второй короткий BACK закрывает приложение. */
    const val EXIT_WINDOW_MS = 4000L

    /** Показана подсказка «нажмите BACK ещё раз» (рисуется оверлеем в App). */
    var exitHint by androidx.compose.runtime.mutableStateOf(false)
    private var exitArmedAt = 0L

    /**
     * Короткий BACK, когда закрывать нечего: первый раз — подсказка, повторный в течение
     * [EXIT_WINDOW_MS] — true (выходить).
     */
    @Synchronized
    fun requestExit(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (exitArmedAt != 0L && now - exitArmedAt <= EXIT_WINDOW_MS) {
            exitArmedAt = 0L; exitHint = false
            return true
        }
        exitArmedAt = now
        exitHint = true
        return false
    }

    @Synchronized
    fun clearExitHint() { exitArmedAt = 0L; exitHint = false }

    @Synchronized
    fun shortBack(): Boolean {
        val h = stack.lastOrNull() ?: return false
        h()
        return true
    }
}
