package com.local.randomringtone

enum class RotationMode(val key: String) {
    CYCLE("cycle"),
    SEQUENTIAL("sequential"),
    RANDOM("random");

    companion object {
        fun fromKey(key: String?): RotationMode =
            entries.firstOrNull { it.key == key } ?: CYCLE
    }
}