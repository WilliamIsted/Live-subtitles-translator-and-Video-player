package com.example.core

object SrtParser {
    private val TIMESTAMP_REGEX = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{3})"""
    )
    private val SHORT_VTT_TIMESTAMP_REGEX = Regex(
        """(\d{2}):(\d{2})\.(\d{3})\s*-->\s*(\d{2}):(\d{2})\.(\d{3})"""
    )
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val BLANK_LINE_REGEX = Regex("\n\\s*\n")

    fun parse(rawContent: String): List<SubtitleCue> {
        val normalized = rawContent
            .replace("\uFEFF", "")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val blocks = normalized.split(BLANK_LINE_REGEX)
        val cues = mutableListOf<SubtitleCue>()
        var nextIndex = 1

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty() || lines.first().startsWith("WEBVTT", ignoreCase = true)) continue

            val timeLineIndex = lines.indexOfFirst {
                TIMESTAMP_REGEX.containsMatchIn(it) || SHORT_VTT_TIMESTAMP_REGEX.containsMatchIn(it)
            }
            if (timeLineIndex == -1) continue

            val timeLine = lines[timeLineIndex]
            val range = parseTimeRange(timeLine) ?: continue
            val textLines = lines.drop(timeLineIndex + 1)
                .map { it.replace(HTML_TAG_REGEX, "").trim() }
                .filter { it.isNotEmpty() }
            if (textLines.isEmpty()) continue

            cues.add(
                SubtitleCue(
                    index = nextIndex++,
                    startMs = range.first,
                    endMs = range.second,
                    text = textLines.joinToString(" "),
                    isHardcodedSource = false,
                )
            )
        }
        return cues.sortedBy { it.startMs }
    }

    private fun parseTimeRange(line: String): Pair<Long, Long>? {
        TIMESTAMP_REGEX.find(line)?.let { m ->
            val g = m.groupValues
            val start = toMillis(g[1].toLong(), g[2].toLong(), g[3].toLong(), g[4].toLong())
            val end = toMillis(g[5].toLong(), g[6].toLong(), g[7].toLong(), g[8].toLong())
            return start to maxOf(end, start + 500L)
        }
        SHORT_VTT_TIMESTAMP_REGEX.find(line)?.let { m ->
            val g = m.groupValues
            val start = toMillis(0L, g[1].toLong(), g[2].toLong(), g[3].toLong())
            val end = toMillis(0L, g[4].toLong(), g[5].toLong(), g[6].toLong())
            return start to maxOf(end, start + 500L)
        }
        return null
    }

    private fun toMillis(h: Long, m: Long, s: Long, ms: Long): Long =
        ((h * 3600L) + (m * 60L) + s) * 1000L + ms

    fun formatTimecode(ms: Long): String {
        val safe = maxOf(0L, ms)
        val totalSeconds = safe / 1000L
        val minutes = (totalSeconds / 60L) % 60L
        val seconds = totalSeconds % 60L
        val hours = totalSeconds / 3600L
        return if (hours > 0) {
            "%02d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }
}
