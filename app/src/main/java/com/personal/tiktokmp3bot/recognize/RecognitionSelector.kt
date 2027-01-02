package com.personal.tiktokmp3bot.recognize

import com.personal.tiktokmp3bot.TrackRecognition

/**
 * v1.9.4: чистая логика выбора результата Shazam/AudD (альманах §15, recognize).
 * Одна ответственность: решить, какой результат принять, и вернуть причину отказа.
 * Правила: generic-теги отбрасываются; при расхождении двух движков результат не принимается;
 * при совпадении Shazam и AudD результат подтверждён; не-оригинальный звук должен совпасть
 * с названием из метаданных TikTok.
 */
object RecognitionSelector {

    const val REASON_OK = ""
    const val REASON_DISAGREED = "disagreed"
    const val REASON_SHAZAM_MISMATCH = "shazam_mismatch"
    const val REASON_AUDD_MISMATCH = "audd_mismatch"
    const val REASON_NONE = "none"

    data class Selection(
        val chosen: TrackRecognition?,
        val confirmed: Boolean,
        val reason: String,
    )

    fun select(
        shazam: TrackRecognition?,
        audd: TrackRecognition?,
        tiktokTitle: String,
        tiktokOriginal: Boolean,
    ): Selection {
        val s = shazam?.takeIf {
            it.title.isNotBlank() && !RecognitionMatching.isLikelyGenericMatch(it.artist, it.title)
        }
        val a = audd?.takeIf {
            it.title.isNotBlank() && !RecognitionMatching.isLikelyGenericMatch(it.artist, it.title)
        }
        val agreed = s != null && a != null && RecognitionMatching.titlesMatch(s.title, a.title)
        if (s != null && a != null && !agreed) {
            return Selection(null, confirmed = false, reason = REASON_DISAGREED)
        }

        fun matchesTiktok(r: TrackRecognition): Boolean =
            tiktokOriginal || RecognitionMatching.titlesMatch(r.title, tiktokTitle)

        val chosen = when {
            s != null && matchesTiktok(s) && (a == null || RecognitionMatching.titlesMatch(s.title, a.title)) -> s
            a != null && matchesTiktok(a) -> a
            else -> null
        }
        if (chosen != null) {
            return Selection(chosen, confirmed = agreed, reason = REASON_OK)
        }

        val reason = when {
            s != null -> REASON_SHAZAM_MISMATCH
            a != null -> REASON_AUDD_MISMATCH
            else -> REASON_NONE
        }
        return Selection(null, confirmed = false, reason = reason)
    }
}
