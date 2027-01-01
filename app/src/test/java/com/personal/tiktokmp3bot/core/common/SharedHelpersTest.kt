package com.personal.tiktokmp3bot.core.common

import org.junit.Assert.assertEquals
import org.junit.Test

/** JVM-тесты общих helper'ов (альманах §37, §40). */
class SharedHelpersTest {

    @Test
    fun fmtDur() {
        assertEquals("", Format.fmtDur(0))
        assertEquals("0:45", Format.fmtDur(45))
        assertEquals("3:32", Format.fmtDur(212))
    }

    @Test
    fun sha256_knownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Hash.sha256("abc".toByteArray())
        )
    }

    @Test
    fun encodeUrl() {
        assertEquals("hello%20world", Text.encodeUrl("hello world"))
    }

    @Test
    fun unescapeHtml() {
        assertEquals("a&b'c\"d<e>f", Text.unescapeHtml("a&amp;b&#39;c&quot;d&lt;e&gt;f"))
    }
}
