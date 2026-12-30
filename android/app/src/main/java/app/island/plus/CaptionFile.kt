package app.island.plus

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.RandomAccess

data class CaptionCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String = ""
)

enum class CaptionDisplay { BOTH, TRANSLATED, ORIGINAL }

/** SRT and WebVTT are treated as text. No embedded styles or external resources are loaded. */
object CaptionFile {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_CUES = 10_000
    const val MAX_CUE_CHARS = 2_000
    private const val MAX_TIME = 3_599_999_999L // 999:59:59,999
    private const val MAX_LINES = 32
    private const val MAX_EXPORT_CHARS = 8 * 1024 * 1024
    private val time = Regex("""(?:(\d{1,3}):)?(\d{1,2}):(\d{1,2})(?:[.,](\d{1,3}))?""")
    private val metadata = Regex("""(?:NOTE|STYLE|REGION)(?:\s.*)?""", RegexOption.IGNORE_CASE)
    private val lineBreak = Regex("""(?i)<br\s*/?>""")
    private val markup = Regex(
        """(?i)<!--[^<>]*-->|</?[a-z][^<>]*>|<\d{1,3}:\d\d(?::\d\d)?[.,]\d{1,3}>|\{\\[^{}]*\}"""
    )
    private val entity = Regex("""(?i)&(amp|lt|gt|quot|apos|nbsp|lrm|rlm|#\d{1,7}|#x[0-9a-f]{1,6});""")
    private val controls = Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F-\u009F\u202A-\u202E\u2066-\u2069\uFEFF]""")

    private fun decode(bytes: ByteArray): String {
        require(bytes.isNotEmpty()) { "字幕文件为空" }
        require(bytes.size <= MAX_BYTES) { "字幕文件超过 2 MB，请分段导入" }
        fun octet(i: Int) = bytes.getOrNull(i)?.toInt()?.and(255)
        val encodings = when {
            octet(0) == 239 && octet(1) == 187 && octet(2) == 191 -> listOf("UTF-8")
            (octet(0) == 255 && octet(1) == 254) || (octet(0) == 254 && octet(1) == 255) -> listOf("UTF-16")
            else -> listOf("UTF-8", "GB18030", "GBK", "GB2312")
        }
        for (name in encodings) {
            if (!Charset.isSupported(name)) continue
            try {
                val text = Charset.forName(name).newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                require('\u0000' !in text) { "文件含有非文本数据，请选择 SRT 或 WebVTT 字幕" }
                return text.removePrefix("\uFEFF")
            } catch (_: CharacterCodingException) {
                // Do not silently replace broken characters in a file marked with a UTF BOM.
            }
        }
        throw IllegalArgumentException("无法识别字幕编码，请另存为 UTF-8 后重试")
    }

    private fun millis(stamp: String, line: Int): Long {
        val parts = time.matchEntire(stamp)?.groupValues
            ?: throw IllegalArgumentException("第 $line 行的字幕时间格式有误")
        val hours = parts[1].toLongOrNull() ?: 0L
        val minutes = parts[2].toInt()
        val seconds = parts[3].toInt()
        require(minutes < 60 && seconds < 60) { "第 $line 行的字幕时间超出范围" }
        return ((hours * 60 + minutes) * 60 + seconds) * 1000 + parts[4].padEnd(3, '0').toInt()
    }

    internal fun clean(line: String): String {
        val stripped = markup.replace(lineBreak.replace(line, "\n"), "")
        val decoded = entity.replace(stripped) { hit ->
            val code = hit.groupValues[1].lowercase()
            when (code) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                "lrm", "rlm" -> ""
                else -> {
                    val n = if (code.startsWith("#x")) code.drop(2).toInt(16) else code.drop(1).toInt()
                    if (n < 32 || n > 0x10FFFF || n in 0xD800..0xDFFF) "" else String(Character.toChars(n))
                }
            }
        }
        return controls.replace(decoded, "")
    }

    fun parse(bytes: ByteArray): List<CaptionCue> {
        val rows = ArrayList<CaptionCue>()
        val lines = ArrayList<String>()
        var start = -1L
        var end = 0L
        var length = 0
        var timings = 0
        var skipBlock = false
        var cueNumber: Int? = null

        fun finish() {
            if (start >= 0 && lines.isNotEmpty()) rows += CaptionCue(start, end, lines.joinToString("\n"))
            start = -1L
            length = 0
            cueNumber = null
            lines.clear()
        }

        for ((index, raw) in decode(bytes).lineSequence().withIndex()) {
            val n = index + 1
            require(n <= 100_000 && raw.length <= 4096) { "字幕行数过多或单行超过 4,096 字，请分段导入" }
            val line = raw.trim()
            if (line.isEmpty()) {
                finish()
                skipBlock = false
                continue
            }
            if (skipBlock) continue
            if (start < 0 && metadata.matches(line)) {
                skipBlock = true
                continue
            }
            val arrow = line.indexOf("-->")
            if (arrow >= 0 && (start < 0 || line.first().isDigit())) {
                // Some SRT writers omit the blank line before the next numerical cue ID.
                val next = cueNumber?.let { it + 1 }
                val numbered = start >= 0 && next != null && lines.size > 1 && lines.last().toIntOrNull() == next
                if (numbered) lines.removeAt(lines.lastIndex)
                if (start >= 0) {
                    finish()
                    if (numbered) cueNumber = next
                }
                timings++
                require(timings <= MAX_CUES) { "字幕超过 10,000 条，请分段导入" }
                start = millis(line.take(arrow).trim(), n)
                end = millis(line.substring(arrow + 3).trim().takeWhile { !it.isWhitespace() }, n)
                require(end > start) { "第 $n 行的结束时间必须晚于开始时间" }
            } else if (start < 0) {
                // Ignore file headers, metadata and optional SRT/WebVTT identifiers.
                cueNumber = line.toIntOrNull()
            } else {
                for (piece in clean(line).lineSequence()) {
                    val text = piece.trim()
                    if (text.isEmpty()) continue
                    length += text.length + if (lines.isEmpty()) 0 else 1
                    require(lines.size < MAX_LINES && length <= MAX_CUE_CHARS) {
                        "第 $n 行所在字幕超过 32 行或 2,000 字，请拆分"
                    }
                    lines += text
                }
            }
        }
        finish()
        require(rows.isNotEmpty()) { "没有找到带时间轴和正文的字幕，请选择 SRT 或 WebVTT 文件" }
        return timeline(rows)
    }

    fun displayText(cue: CaptionCue, display: CaptionDisplay): String {
        val source = cue.text.trim()
        val translated = cue.translation.trim()
        return when {
            translated.isBlank() || display == CaptionDisplay.ORIGINAL || source == translated -> source
            display == CaptionDisplay.TRANSLATED || source.isEmpty() -> translated
            else -> "$source\n$translated"
        }
    }

    fun plainText(cues: List<CaptionCue>, display: CaptionDisplay): String = export(cues, display, false)
    fun toSrt(cues: List<CaptionCue>, display: CaptionDisplay): String = export(cues, display, true)

    private fun timestamp(ms: Long): String {
        fun pair(value: Long) = value.toString().padStart(2, '0')
        return pair(ms / 3_600_000) + ":" + pair(ms / 60_000 % 60) + ":" +
            pair(ms / 1000 % 60) + "," + (ms % 1000).toString().padStart(3, '0')
    }

    private fun export(cues: List<CaptionCue>, display: CaptionDisplay, srt: Boolean) = buildString {
        require(cues.size <= MAX_CUES) { "字幕超过 10,000 条，请分段导出" }
        var number = 0
        for (cue in cues) {
            require(cue.text.length <= MAX_CUE_CHARS && cue.translation.length <= MAX_CUE_CHARS * 2) {
                "单条字幕或译文过长，请拆分后导出"
            }
            val content = controls.replace(displayText(cue, display), "").lineSequence()
                .map(String::trim).filter(String::isNotEmpty).joinToString("\n")
            if (content.isEmpty()) continue
            if (number > 0) append(if (srt) "\n\n" else "\n")
            number++
            if (srt) {
                require(cue.startMs >= 0 && cue.endMs > cue.startMs && cue.endMs <= MAX_TIME) {
                    "字幕时间无效，无法导出 SRT"
                }
                append(number).append('\n')
                append(timestamp(cue.startMs)).append(" --> ").append(timestamp(cue.endMs)).append('\n')
                append(content.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
            } else append(content)
            require(length <= MAX_EXPORT_CHARS) { "导出文本过长，请分段导出" }
        }
    }

    /** Rebuild this immutable index after applying translations to a list. parse() already builds it. */
    fun timeline(cues: List<CaptionCue>): List<CaptionCue> {
        require(cues.size <= MAX_CUES) { "字幕超过 10,000 条，请分段导入" }
        return if (cues is Timeline || cues.isEmpty()) cues else Timeline(cues.sortedBy { it.startMs })
    }

    /** Half-open intervals. Among overlaps the latest start wins, then the last cue in the file. */
    fun active(cues: List<CaptionCue>, positionMs: Long): CaptionCue? {
        if (positionMs < 0 || cues.isEmpty()) return null
        if (cues is Timeline) return cues.at(positionMs)
        var found: CaptionCue? = null
        for (cue in cues) {
            if (cue.startMs <= positionMs && positionMs < cue.endMs &&
                (found == null || cue.startMs >= found.startMs)) found = cue
        }
        return found
    }

    // Each node stores the maximum end of its descendants. A seek can skip whole expired ranges
    // and find an earlier, still visible cue in O(log n), even after a long burst of short overlaps.
    private class Timeline(private val rows: List<CaptionCue>) : AbstractList<CaptionCue>(), RandomAccess {
        override val size get() = rows.size
        override fun get(index: Int) = rows[index]
        private val base = Integer.highestOneBit(rows.size - 1).coerceAtLeast(1) * 2
        private val ends = LongArray(base * 2)
        init {
            rows.forEachIndexed { i, cue -> ends[base + i] = cue.endMs }
            for (i in base - 1 downTo 1) ends[i] = maxOf(ends[2 * i], ends[2 * i + 1])
        }

        fun at(ms: Long): CaptionCue? {
            var lo = 0
            var hi = size
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (rows[mid].startMs <= ms) lo = mid + 1 else hi = mid
            }
            if (lo == 0) return null
            var node = base + lo - 1
            if (ends[node] > ms) return rows[lo - 1]
            while (node > 1) {
                if (node % 2 == 1 && ends[node - 1] > ms) {
                    node--
                    while (node < base) node = if (ends[node * 2 + 1] > ms) node * 2 + 1 else node * 2
                    return rows[node - base]
                }
                node /= 2
            }
            return null
        }
    }
}
