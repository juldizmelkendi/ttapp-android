package com.personal.tiktokmp3bot.core.common

/**
 * v1.9.2: общее форматирование (переиспользование, альманах §40).
 * fmtDur — единый формат длительности. fmtUptime намеренно НЕ унифицирован:
 * BotEngine и MainActivity используют разные форматы — сводить осознанно, не вслепую.
 */
object Format {
    fun fmtDur(sec: Int): String {
        if (sec <= 0) return ""
        return "%d:%02d".format(sec / 60, sec % 60)
    }
}
