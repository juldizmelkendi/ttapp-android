package com.personal.tiktokmp3bot.telegram.action

import com.personal.tiktokmp3bot.telegram.render.StatusTextBuilder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * v1.9.6: UX-канон (§19.3–19.4, F5/F7) — per-item статус-сообщение у ссылки.
 * Живёт, пока пункт обрабатывается; кадр анимации меняется не чаще раза в секунду.
 * При успехе сообщение удаляется (финал — аудио). При ошибке остаётся с кнопкой «Повторить».
 */
class ItemStatusReporter(
    private val send: (String) -> Long,
    private val edit: (Long, String) -> Unit,
    private val delete: (Long) -> Unit,
    private val onError: (Long, String) -> Unit = { _, _ -> },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val frameIntervalMs: Long = StatusAnimator.FRAME_INTERVAL_MS,
    private val minEditIntervalMs: Long = 1000L,
) : AutoCloseable {

    private val stopLatch = CountDownLatch(1)
    private var ticker: Thread? = null
    private var msgId = 0L
    private var startedAt = 0L
    private var started = false
    private var text = ""
    private var lastFrame = ""
    private var finished = false
    private var throttle: EditThrottle? = null

    @Synchronized
    fun start() {
        if (ticker != null) return
        startedAt = clock()
        started = true
        ticker = Thread {
            while (true) {
                val stopped = runCatching {
                    stopLatch.await(frameIntervalMs, TimeUnit.MILLISECONDS)
                }.getOrDefault(true)
                if (stopped) break
                runCatching { tick() }
            }
        }.apply {
            isDaemon = true
            name = "item-status"
            start()
        }
    }

    /** Задаёт текст статуса. Первый вызов создаёт сообщение. */
    @Synchronized
    fun setText(newText: String) {
        if (finished || newText == text) return
        text = newText
        val frame = currentFrame()
        val rendered = StatusTextBuilder.itemStatusText(text, frame)
        if (msgId <= 0L) {
            msgId = send(rendered)
            lastFrame = frame
            if (msgId > 0L) {
                val id = msgId
                throttle = EditThrottle(minEditIntervalMs, clock) { t -> edit(id, t) }
            }
        } else {
            throttle?.offer(rendered)
            lastFrame = frame
        }
    }

    /** Успех: остановить анимацию и удалить временное статус-сообщение. */
    @Synchronized
    fun finishSuccess() {
        if (finished) return
        finished = true
        val id = msgId
        msgId = 0L
        stopTicker()
        if (id > 0L) delete(id)
    }

    /** Ошибка: остановить анимацию, оставить сообщение с причиной и кнопкой «Повторить». */
    @Synchronized
    fun finishError(finalText: String) {
        if (finished) return
        finished = true
        val id = msgId
        msgId = 0L
        stopTicker()
        if (id > 0L) onError(id, finalText)
    }

    @Synchronized
    private fun tick() {
        if (finished || msgId <= 0L || text.isBlank()) return
        val frame = currentFrame()
        if (frame == lastFrame) return
        lastFrame = frame
        throttle?.offer(StatusTextBuilder.itemStatusText(text, frame))
    }

    private fun currentFrame(): String =
        if (started) StatusAnimator.frameAtMs(clock() - startedAt) else ""

    private fun stopTicker() {
        stopLatch.countDown()
        ticker?.interrupt()
        ticker = null
    }

    override fun close() {
        stopTicker()
    }
}
