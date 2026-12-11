package com.cuber.bookvoice

import java.text.BreakIterator
import kotlin.math.roundToLong

/** История звучавших кусков книги для отката после паузы. Заполняется на главном потоке. */
internal class PlaybackHistory {
    data class Fragment(val pos: Long, val part: Int, val text: String, val shortFirst: Boolean)

    data class Resume(val fragment: Fragment, val filePositionMs: Long?, val textOffset: Int = 0)

    private class Heard(
        val fragment: Fragment,
        val id: Long,
        val startedAt: Long,
        val fileStartMs: Long? = null,
        val speed: Float = 1f,
        val textStart: Int = 0,
    ) {
        val ranges = ArrayList<Pair<Long, Int>>()
        var durationMs = 0L
        var fileEndMs: Long? = null
    }

    private val heard = ArrayDeque<Heard>()
    private var active: Heard? = null
    private var heardMs = 0L
    val completedCount: Int get() = heard.size

    fun fileStarted(fragment: Fragment, id: Long, now: Long, startMs: Long, speed: Float) {
        active = Heard(fragment, id, now, startMs, speed)
    }

    fun fileEnded(id: Long, durationMs: Long?, now: Long) {
        val item = active?.takeIf { it.id == id } ?: return
        val start = item.fileStartMs ?: return
        val end = durationMs ?: (start + ((now - item.startedAt) * item.speed).roundToLong())
        finishFile(item, start, end)
    }

    fun directStarted(fragment: Fragment, id: Long, now: Long, textOffset: Int) {
        val item = active
        if (item != null && item.fileStartMs == null) {
            if (item.id == id) return
            directEnded(item.id, now)
        }
        active = Heard(fragment, id, now, textStart = textOffset)
    }

    fun directRange(id: Long, now: Long, start: Int) {
        val item = active?.takeIf { it.fileStartMs == null && it.id == id } ?: return
        item.ranges.add((now - item.startedAt).coerceAtLeast(0L) to (item.textStart + start))
    }

    fun directEnded(id: Long, now: Long) {
        val item = active?.takeIf { it.fileStartMs == null && it.id == id } ?: return
        item.durationMs = (now - item.startedAt).coerceAtLeast(0L)
        store(item)
    }

    fun pause(now: Long, fileId: Long?, filePositionMs: Long): Resume? {
        val item = active
        if (item != null) {
            val start = item.fileStartMs
            if (start == null) directEnded(item.id, now)
            else if (item.id == fileId) finishFile(item, start, filePositionMs)
        }
        active = null
        var remaining = REPLAY_MS
        for (index in heard.lastIndex downTo 0) {
            val segment = heard[index]
            if (remaining > segment.durationMs && index > 0) {
                remaining -= segment.durationMs
                continue
            }
            val end = segment.fileEndMs
            return if (end != null) {
                val start = checkNotNull(segment.fileStartMs)
                Resume(segment.fragment, (end - (remaining * segment.speed).roundToLong()).coerceAtLeast(start))
            } else {
                Resume(segment.fragment, null, wordOffset(segment, segment.durationMs - remaining))
            }
        }
        return null
    }

    fun clear() {
        active = null
        heard.clear()
        heardMs = 0L
    }

    private fun finishFile(item: Heard, start: Long, end: Long) {
        item.fileEndMs = end.coerceAtLeast(start)
        item.durationMs = ((end - start).coerceAtLeast(0L) / item.speed.toDouble()).roundToLong()
        store(item)
    }

    private fun store(item: Heard) {
        active = null
        if (item.durationMs <= 0) return
        heard.addLast(item)
        heardMs += item.durationMs
        while (heard.size > MAX_FRAGMENTS || heardMs - heard.first().durationMs >= REPLAY_MS) {
            heardMs -= heard.removeFirst().durationMs
        }
    }

    private fun wordOffset(item: Heard, targetMs: Long): Int {
        val text = Roles.stripped(item.fragment.text)
        if (text.isEmpty()) return 0
        val offset = (item.ranges.lastOrNull { it.first <= targetMs }?.second ?: item.textStart)
            .coerceIn(0, text.lastIndex)
        if (offset == 0) return 0
        val words = BreakIterator.getWordInstance().apply { setText(text) }
        return if (words.isBoundary(offset)) offset else words.preceding(offset).coerceAtLeast(0)
    }

    private companion object {
        const val REPLAY_MS = 5_000L
        const val MAX_FRAGMENTS = 64
    }
}
