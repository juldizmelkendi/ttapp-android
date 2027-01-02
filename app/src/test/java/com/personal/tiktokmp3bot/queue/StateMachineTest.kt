package com.personal.tiktokmp3bot.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateMachineTest {

    @Test
    fun allowsHappyPathFromQueuedToDone() {
        val path = listOf(
            ItemState.QUEUED, ItemState.RESOLVING, ItemState.FETCHING,
            ItemState.RECOGNIZING, ItemState.FULLTRACK, ItemState.SENDING, ItemState.DONE,
        )
        path.zipWithNext().forEach { (from, to) ->
            assertTrue("$from -> $to", StateMachine.canTransition(from, to))
        }
    }

    @Test
    fun allowsSelfTransitionButBlocksBackwardJump() {
        assertTrue(StateMachine.canTransition(ItemState.RESOLVING, ItemState.RESOLVING))
        assertFalse(StateMachine.canTransition(ItemState.SENDING, ItemState.QUEUED))
        assertFalse(StateMachine.canTransition(ItemState.DONE, ItemState.FETCHING))
    }

    @Test
    fun terminalStatesCannotChange() {
        assertTrue(StateMachine.isFinal(ItemState.DONE))
        assertTrue(StateMachine.isFinal(ItemState.DUPLICATE))
        assertTrue(StateMachine.isFinal(ItemState.CANCELED))
        assertFalse(StateMachine.isFinal(ItemState.FAILED))
        assertFalse(StateMachine.canTransition(ItemState.DONE, ItemState.QUEUED))
        assertFalse(StateMachine.canTransition(ItemState.CANCELED, ItemState.QUEUED))
    }

    @Test
    fun retryOnlyFromFailedOrNotFound() {
        assertEquals(ItemState.QUEUED, StateMachine.retry(ItemState.FAILED))
        assertEquals(ItemState.QUEUED, StateMachine.retry(ItemState.NOT_FOUND))
        assertNull(StateMachine.retry(ItemState.DONE))
        assertNull(StateMachine.retry(ItemState.QUEUED))
        assertFalse(StateMachine.canRetry(ItemState.SENDING))
    }
}
