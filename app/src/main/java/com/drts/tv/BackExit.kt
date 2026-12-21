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

    @Synchronized
    fun shortBack(): Boolean {
        val h = stack.lastOrNull() ?: return false
        h()
        return true
    }
}
