package com.personal.tiktokmp3bot.queue

import com.personal.tiktokmp3bot.core.QueueStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ItemStateTest {

    @Test
    fun parseReadsKnownNamesAndRejectsUnknown() {
        assertEquals(ItemState.RECOGNIZING, ItemState.parse("RECOGNIZING"))
        assertEquals(ItemState.QUEUED, ItemState.parse("QUEUED"))
        assertNull(ItemState.parse("BOGUS"))
        assertNull(ItemState.parse(null))
    }

    @Test
    fun ofFallsBackToQueueStatusWhenRawIsBlank() {
        assertEquals(ItemState.DONE, ItemState.of("", QueueStatus.DONE))
        assertEquals(ItemState.FAILED, ItemState.of(null, QueueStatus.ERROR))
        assertEquals(ItemState.FETCHING, ItemState.of("", QueueStatus.WORKING))
        assertEquals(ItemState.QUEUED, ItemState.of("", QueueStatus.QUEUED))
        assertEquals(ItemState.SENDING, ItemState.of("SENDING", QueueStatus.WORKING))
    }

    @Test
    fun fromErrorMapsMissingVideoToNotFound() {
        assertEquals(
            ItemState.NOT_FOUND,
            ItemState.fromError("Это видео удалено, скрыто или закрыто настройками приватности.")
        )
        assertEquals(
            ItemState.NOT_FOUND,
            ItemState.fromError("TikTok закрыл этот ролик для нашего региона.")
        )
        assertEquals(ItemState.FAILED, ItemState.fromError("Пропала связь или сайт отвечает слишком долго."))
    }

    @Test
    fun everyStateHasEmojiAndLabel() {
        ItemState.values().forEach { state ->
            assert(state.emoji.isNotBlank()) { "no emoji for $state" }
            assert(state.label.isNotBlank()) { "no label for $state" }
        }
    }
}
