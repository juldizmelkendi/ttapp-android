package com.personal.tiktokmp3bot

import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogEntry(val ts: String, val msg: String)

object BotState {
    val running = MutableStateFlow(false)
    val botUsername = MutableStateFlow("")
    val sentCount = MutableStateFlow(0)
    val recognizedCount = MutableStateFlow(0)
    val errorCount = MutableStateFlow(0)
    val logs = MutableStateFlow<List<LogEntry>>(emptyList())

    fun log(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val updated = (listOf(LogEntry(ts, msg)) + logs.value).take(120)
        logs.value = updated
    }
}
