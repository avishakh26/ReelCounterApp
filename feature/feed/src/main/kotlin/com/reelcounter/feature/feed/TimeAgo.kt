package com.reelcounter.feature.feed

import java.time.Duration
import java.time.Instant

/** How long ago something happened, in the largest whole unit. */
sealed interface TimeAgo {
    data object JustNow : TimeAgo
    data class Minutes(val value: Int) : TimeAgo
    data class Hours(val value: Int) : TimeAgo
    data class Days(val value: Int) : TimeAgo
    data class Weeks(val value: Int) : TimeAgo

    /** Older than about a year: show a date instead. */
    data object Older : TimeAgo
}

fun timeAgo(created: Instant, now: Instant): TimeAgo {
    val elapsed = Duration.between(created, now)
    return when {
        elapsed.isNegative || elapsed.toMinutes() < 1 -> TimeAgo.JustNow
        elapsed.toHours() < 1 -> TimeAgo.Minutes(elapsed.toMinutes().toInt())
        elapsed.toDays() < 1 -> TimeAgo.Hours(elapsed.toHours().toInt())
        elapsed.toDays() < 7 -> TimeAgo.Days(elapsed.toDays().toInt())
        elapsed.toDays() < 365 -> TimeAgo.Weeks((elapsed.toDays() / 7).toInt())
        else -> TimeAgo.Older
    }
}

/** Parses the server's ISO timestamp; null if it isn't one. */
fun parseInstant(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()
    ?: runCatching { java.time.OffsetDateTime.parse(text).toInstant() }.getOrNull()
