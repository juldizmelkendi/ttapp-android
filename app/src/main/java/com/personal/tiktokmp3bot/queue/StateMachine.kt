package com.personal.tiktokmp3bot.queue

/**
 * v1.9.7: альманах §19.3 — машина состояний пункта очереди (F5/F7).
 * Чистая логика без Android; переходы проверяются JVM-тестами.
 */
object StateMachine {

    private val transitions: Map<ItemState, Set<ItemState>> = mapOf(
        ItemState.QUEUED to setOf(
            ItemState.RESOLVING, ItemState.FETCHING, ItemState.RECOGNIZING,
            ItemState.FULLTRACK, ItemState.SENDING, ItemState.DUPLICATE,
            ItemState.FAILED, ItemState.NOT_FOUND, ItemState.CANCELED,
        ),
        ItemState.RESOLVING to setOf(
            ItemState.FETCHING, ItemState.FAILED, ItemState.NOT_FOUND, ItemState.CANCELED,
        ),
        ItemState.FETCHING to setOf(
            ItemState.RESOLVING, ItemState.RECOGNIZING, ItemState.FULLTRACK,
            ItemState.SENDING, ItemState.FAILED, ItemState.NOT_FOUND, ItemState.CANCELED,
        ),
        ItemState.RECOGNIZING to setOf(
            ItemState.RESOLVING, ItemState.FULLTRACK, ItemState.SENDING,
            ItemState.FAILED, ItemState.CANCELED,
        ),
        ItemState.FULLTRACK to setOf(
            ItemState.SENDING, ItemState.FAILED, ItemState.CANCELED,
        ),
        ItemState.SENDING to setOf(ItemState.DONE, ItemState.FAILED),
        ItemState.FAILED to setOf(ItemState.QUEUED, ItemState.CANCELED),
        ItemState.NOT_FOUND to setOf(ItemState.QUEUED, ItemState.CANCELED),
        ItemState.DONE to emptySet(),
        ItemState.DUPLICATE to emptySet(),
        ItemState.CANCELED to emptySet(),
    )

    fun canTransition(from: ItemState, to: ItemState): Boolean =
        from == to || transitions[from]?.contains(to) == true

    /** Конечное состояние: повтор и отмена не меняют его. */
    fun isFinal(state: ItemState): Boolean = transitions[state]?.isEmpty() == true

    /** Повтор разрешён только после ошибки или «не найдено». */
    fun canRetry(state: ItemState): Boolean =
        state == ItemState.FAILED || state == ItemState.NOT_FOUND

    fun retry(from: ItemState): ItemState? =
        if (canRetry(from)) ItemState.QUEUED else null
}
