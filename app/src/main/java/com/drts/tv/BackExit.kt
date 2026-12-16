package com.drts.tv

/**
 * Центральный узел обработки короткого BACK.
 * MainActivity перехватывает все события BACK: короткое нажатие уходит активному экрану
 * через shortBack(), долгое удержание (>= HOLD_MS или повторы клавиши) закрывает приложение.
 * Экраны кладут сюда свои обработчики (верхний в стеке — активный).
 */
object BackHub {
    const val HOLD_MS = 600L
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
