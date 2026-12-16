package com.example.allowlistbrowser

import java.time.Instant

/** A local override of the saved schedule. Older installations stored manual pauses as booleans. */
sealed interface GeneralAccessPause {
    object None : GeneralAccessPause
    object Manual : GeneralAccessPause
    object UntilPin : GeneralAccessPause
    data class UntilOpening(val opening: Instant) : GeneralAccessPause

    fun activeAt(at: Instant): Boolean = when (this) {
        None -> false
        is UntilOpening -> at < opening
        Manual, UntilPin -> true
    }

    fun encode(): String = when (this) {
        None -> "false"
        Manual -> "true"
        UntilPin -> "pin"
        is UntilOpening -> "until " + opening.toEpochMilli()
    }

    companion object {
        fun decode(text: String?) = when (text) {
            "false" -> None
            "true" -> Manual
            "pin" -> UntilPin
            else -> text?.takeIf { it.startsWith("until ") }?.substringAfter("until ")
                ?.toLongOrNull()?.takeIf { it > 0 }?.let { UntilOpening(Instant.ofEpochMilli(it)) } ?: UntilPin
        }
    }
}
