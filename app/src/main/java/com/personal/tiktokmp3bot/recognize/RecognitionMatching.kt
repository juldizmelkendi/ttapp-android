package com.personal.tiktokmp3bot.recognize

import java.util.Locale

/**
 * v1.9.2: чистая логика матчинга распознавания (вынесена из BotEngine по альманаху §15).
 * Одна ответственность: нормализация и сравнение названий, фильтр generic-тегов.
 * Тестируется на JVM (без Android). Поведение сохранено 1:1.
 */
object RecognitionMatching {

    fun normTitle(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^a-zа-яёіїєґ0-9]+"), " ").trim()

    fun titlesMatch(a: String, b: String): Boolean {
        val na = normTitle(a)
        val nb = normTitle(b)
        if (na.isBlank() || nb.isBlank()) return true
        if (na == nb) return true
        if (na.contains(nb) || nb.contains(na)) return true
        val ta = na.split(" ").filter { it.length > 2 }.toSet()
        val tb = nb.split(" ").filter { it.length > 2 }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return true
        val inter = ta.intersect(tb).size
        return inter >= maxOf(1, minOf(ta.size, tb.size) / 2)
    }

    fun isLikelyGenericMatch(artist: String, title: String): Boolean {
        val combined = "$artist $title".lowercase()
        val keywords = listOf(
            "sleep music", "музыка для сна", "для сна", "white noise", "белый шум",
            "brown noise", "pink noise", "rain sounds", "звуки дождя", "relaxing rain",
            "deep sleep", "meditation music", "звуки природы", "nature sounds",
            "study music", "focus music", "spa music"
        )
        return keywords.any { combined.contains(it) }
    }
}
