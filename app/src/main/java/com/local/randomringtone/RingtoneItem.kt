package com.local.randomringtone

data class RingtoneItem(
    val id: String,
    val uri: String,
    val name: String,
    val mimeType: String = "audio/mpeg",
    val durationMs: Long = 0L,
    val enabled: Boolean = true,
    val isTrimmed: Boolean = false
)