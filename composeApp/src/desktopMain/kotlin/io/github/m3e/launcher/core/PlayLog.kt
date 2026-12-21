package io.github.m3e.launcher.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One time the game was open. [name] is kept so the record still reads well after the instance is deleted. */
@Serializable
data class PlaySession(val instance: String, val name: String, val start: Long, val ms: Long)

/** Play sessions, one JSON object per line in playlog.jsonl. It stays on this computer. */
class PlayLog(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized fun add(s: PlaySession) {
        if (s.ms < MIN_MS) return
        file.parentFile.mkdirs()
        file.appendText(json.encodeToString(PlaySession.serializer(), s) + "\n")
    }

    @Synchronized fun load(): List<PlaySession> = if (!file.isFile) emptyList() else file.readLines()
        .mapNotNull { l -> runCatching { json.decodeFromString(PlaySession.serializer(), l) }.getOrNull() }

    /** Adds sessions from a backup that are not here yet. */
    @Synchronized fun merge(others: List<PlaySession>) {
        val known = load().map { it.instance to it.start }.toSet()
        others.filter { (it.instance to it.start) !in known }.forEach(::add)
    }

    companion object {
        /** Shorter runs are failed starts, not play time. */
        private const val MIN_MS = 10_000L

        /** Play time per day for the [days] days up to [today]; a session over midnight counts for both days. */
        fun perDay(sessions: List<PlaySession>, today: LocalDate, days: Int, zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, Long>> =
            (days - 1 downTo 0).map { back ->
                val day = today.minusDays(back.toLong())
                val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                day to sessions.sumOf { s -> (minOf(s.start + s.ms, to) - maxOf(s.start, from)).coerceAtLeast(0) }
            }

        /** Number of days in a row with play time, ending today or yesterday. */
        fun streak(sessions: List<PlaySession>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Int {
            val days = sessions.flatMap { s -> listOf(s.start, s.start + s.ms).map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } }.toSet()
            val end = if (today in days) today else today.minusDays(1)
            return generateSequence(end) { it.minusDays(1) }.takeWhile { it in days }.count()
        }
    }
}
