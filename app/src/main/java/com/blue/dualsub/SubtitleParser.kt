package com.blue.dualsub

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class Cue(val startMs: Long, val endMs: Long, val text: String)

object SubtitleParser {

    private val timeRe = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})""")
    private val tagRe = Regex("""<[^>]*>|\{[^}]*\}""")

    fun load(file: File): List<Cue> = parse(decode(file.readBytes()))

    /** Handles BOMs, UTF-8, and Polish legacy encodings (windows-1250 / ISO-8859-2). */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte())
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)

        try {
            val dec = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return dec.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            // not UTF-8, fall through
        }

        // ą ś ź (and capitals) are the letters whose byte differs between the two encodings
        var cp1250 = 0
        var iso = 0
        for (b in bytes) {
            when (b.toInt() and 0xFF) {
                0x9C, 0x9F, 0x8C, 0x8F, 0xB9, 0xA5 -> cp1250++
                0xB1, 0xB6, 0xBC, 0xA1, 0xA6, 0xAC -> iso++
            }
        }
        val cs = if (iso > cp1250) Charset.forName("ISO-8859-2") else Charset.forName("windows-1250")
        return String(bytes, cs)
    }

    /** Parses SRT and simple WebVTT. */
    fun parse(text: String): List<Cue> {
        val cues = ArrayList<Cue>()
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n")
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.contains("-->")) {
                val parts = line.split("-->")
                val s = parseTime(parts[0])
                val e = parseTime(parts[1])
                i++
                val sb = StringBuilder()
                while (i < lines.size && lines[i].isNotBlank()) {
                    val t = tagRe.replace(lines[i], "").trim()
                    if (t.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append('\n')
                        sb.append(t)
                    }
                    i++
                }
                if (s != null && e != null && sb.isNotEmpty()) cues.add(Cue(s, e, sb.toString()))
            } else {
                i++
            }
        }
        cues.sortBy { it.startMs }
        return cues
    }

    private fun parseTime(s: String): Long? {
        val m = timeRe.find(s) ?: return null
        val h = m.groupValues[1].ifEmpty { "0" }.toLong()
        val min = m.groupValues[2].toLong()
        val sec = m.groupValues[3].toLong()
        val ms = m.groupValues[4].padEnd(3, '0').toLong()
        return ((h * 60 + min) * 60 + sec) * 1000 + ms
    }

    fun cueAt(cues: List<Cue>, t: Long): Cue? {
        var lo = 0
        var hi = cues.size - 1
        var idx = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= t) { idx = mid; lo = mid + 1 } else hi = mid - 1
        }
        var k = idx
        var n = 0
        while (k >= 0 && n < 4) {
            if (t < cues[k].endMs) return cues[k]
            k--; n++
        }
        return null
    }
}
