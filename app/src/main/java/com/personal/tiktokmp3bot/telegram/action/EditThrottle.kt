package com.personal.tiktokmp3bot.telegram.action

/**
 * v1.9.6: UX-канон (§19.5, F7) — троттлинг правок сообщения Telegram.
 * Отправляет не чаще одного раза в [minIntervalMs]; промежуточные тексты
 * схлопываются до последнего и уходят при [flush].
 */
class EditThrottle(
    private val minIntervalMs: Long = 1000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val send: (String) -> Unit,
) {
    private var lastSentAt = Long.MIN_VALUE
    private var lastText = ""
    private var pendingText: String? = null

    @Synchronized
    fun offer(text: String) {
        if (text == lastText) {
            pendingText = null
            return
        }
        val now = clock()
        if (lastSentAt == Long.MIN_VALUE || now - lastSentAt >= minIntervalMs) {
            sendNow(text, now)
            pendingText = null
        } else {
            pendingText = text
        }
    }

    /** Отправляет отложенный текст, если он отличается от последнего отправленного. */
    @Synchronized
    fun flush(): Boolean {
        val pending = pendingText ?: return false
        pendingText = null
        if (pending == lastText) return false
        sendNow(pending, clock())
        return true
    }

    @Synchronized
    fun lastSent(): String = lastText

    @Synchronized
    fun pending(): String? = pendingText

    private fun sendNow(text: String, now: Long) {
        send(text)
        lastText = text
        lastSentAt = now
    }
}
