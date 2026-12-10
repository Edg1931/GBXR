package com.gbxr.core.office

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One project on the office board (GET /v1/projects). */
@Serializable
data class ProjectState(
    val id: String,
    val name: String,
    val repo: String = "",
    val branch: String = "",
    val openPrs: Int? = null,
    /** success, failure, running, none or unknown. */
    val ci: String = "unknown",
    val lastCommitAt: String? = null,
    val lastCommit: String? = null,
    val prTitles: List<String> = emptyList(),
)

@Serializable
data class ProjectBoard(
    /** "github" when live, "snapshot" when the checked-in file was used. */
    val source: String = "snapshot",
    val updatedAt: String = "",
    val projects: List<ProjectState> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): ProjectBoard = json.decodeFromString(serializer(), text)
    }
}

/** Short text for the glasses: a few words per project so it fits a small field of view. */
object ProjectBoardText {
    fun ciLabel(ci: String): String = when (ci) {
        "success" -> "CI passing"
        "failure" -> "CI failing"
        "running" -> "CI running"
        "none" -> "no CI"
        else -> "CI unknown"
    }

    fun ciMark(ci: String): String = when (ci) {
        "success" -> "\u2713"
        "failure" -> "\u2717"
        "running" -> "\u2026"
        else -> "\u00b7"
    }

    fun prLabel(n: Int?): String = when (n) {
        null -> "PRs ?"
        1 -> "1 open PR"
        else -> "$n open PRs"
    }

    /** "3h ago", "2d ago" from an ISO time, or "" when unknown. */
    fun ago(iso: String?, nowMillis: Long): String {
        val t = iso?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return ""
        val min = ((nowMillis - t) / 60_000).coerceAtLeast(0)
        return when {
            min < 60 -> "${min}m ago"
            min < 48 * 60 -> "${min / 60}h ago"
            else -> "${min / (24 * 60)}d ago"
        }
    }

    /** One line per project for the whiteboard itself. */
    fun boardLines(board: ProjectBoard): List<String> =
        board.projects.map { "${ciMark(it.ci)} ${it.name} \u2022 ${it.openPrs ?: "?"} PR" }

    /** Rows for the tap-to-open panel: title plus one detail line each. */
    fun panelRows(board: ProjectBoard, nowMillis: Long, maxDetail: Int = 44): List<Pair<String, String>> =
        board.projects.map { p ->
            val parts = listOf(prLabel(p.openPrs), ciLabel(p.ci), ago(p.lastCommitAt, nowMillis)).filter { it.isNotEmpty() }
            val commit = p.lastCommit?.let { "\n\u201c${clip(it, maxDetail)}\u201d" }.orEmpty()
            "${ciMark(p.ci)} ${p.name}" to parts.joinToString(" \u00b7 ") + commit
        }

    fun sourceLine(board: ProjectBoard, nowMillis: Long): String {
        val age = ago(board.updatedAt.ifBlank { null }, nowMillis)
        return if (board.source == "github") "Live from GitHub" + (if (age.isNotEmpty()) " \u00b7 $age" else "")
        else "Snapshot" + (if (age.isNotEmpty()) " from $age" else "") + " (no live token)"
    }

    fun clip(s: String, max: Int): String = if (s.length <= max) s else s.take(max - 1).trimEnd() + "\u2026"
}
