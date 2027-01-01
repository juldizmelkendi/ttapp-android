package com.personal.tiktokmp3bot.core.common

import java.net.URLEncoder

/**
 * v1.9.2: общие текстовые helper'ы (переиспользование, альманах §40).
 * encodeUrl/unescapeHtml — единые для ingest/fulltrack/preview.
 */
object Text {
    fun encodeUrl(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun unescapeHtml(s: String): String = s
        .replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"")
        .replace("&lt;", "<").replace("&gt;", ">")
}
