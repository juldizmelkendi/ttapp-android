package com.personal.tiktokmp3bot.ingest.resolver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortUrlResolverTest {

    @Test
    fun detectsShortAndCanonicalTikTokUrls() {
        assertTrue(ShortUrlResolver.isShortTikTokUrl("https://vt.tiktok.com/ZSabc123/"))
        assertTrue(ShortUrlResolver.isShortTikTokUrl("https://vm.tiktok.com/ZMxyz789/"))
        assertTrue(ShortUrlResolver.isShortTikTokUrl("https://www.tiktok.com/t/ZP8abcdef/"))
        assertTrue(ShortUrlResolver.isShortTikTokUrl("https://www.tiktok.com/abc12345/"))

        assertFalse(ShortUrlResolver.isShortTikTokUrl("https://www.tiktok.com/@user/video/7400000000000000000"))
        assertFalse(ShortUrlResolver.isShortTikTokUrl("https://www.tiktok.com/@creator/photo/123456"))
    }

    @Test
    fun normalizeResolvedUrlStripsQueryAndTrailingSlash() {
        assertEquals(
            "https://www.tiktok.com/@user/video/7400000000000000000",
            ShortUrlResolver.normalizeResolvedUrl("https://www.tiktok.com/@user/video/7400000000000000000/?is_from_webapp=1")
        )
    }
}
