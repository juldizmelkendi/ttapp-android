package com.personal.tiktokmp3bot.ui.preview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PreviewCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun needsTikTokRefererMatchesOnlyTikTokHosts() {
        assertTrue(PreviewCache.needsTikTokReferer("v16.tiktokcdn.com"))
        assertTrue(PreviewCache.needsTikTokReferer("www.tiktok.com"))
        assertTrue(PreviewCache.needsTikTokReferer("v19.byteoversea.com"))
        assertTrue(PreviewCache.needsTikTokReferer("p16-sign.ibyteimg.com"))
        assertFalse(PreviewCache.needsTikTokReferer("tikwm.com"))
        assertFalse(PreviewCache.needsTikTokReferer(""))
    }

    @Test
    fun hasMp4HeaderChecksFtypBoxAtOffsetFour() {
        val mp4 = File(tmp.root, "ok.mp4").apply {
            writeBytes(byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray() + ByteArray(20))
        }
        assertTrue(PreviewCache.hasMp4Header(mp4))

        val html = File(tmp.root, "page.mp4").apply {
            writeBytes("<html><body>not a video</body></html>".toByteArray())
        }
        assertFalse(PreviewCache.hasMp4Header(html))

        val tiny = File(tmp.root, "tiny.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertFalse(PreviewCache.hasMp4Header(tiny))

        assertFalse(PreviewCache.hasMp4Header(File(tmp.root, "missing.mp4")))
    }
}
