package com.subtitlemaker.app.play

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private fun clock(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** 화면을 좌우로 밀어 이동하기. 화면 폭을 다 밀면 영상 길이의 1/4(1분~5분 사이)만큼 움직인다. */
object SwipeSeek {
    fun spanMs(durationMs: Long): Long =
        if (durationMs <= 0) 90_000 else (durationMs / 4).coerceIn(60_000, 300_000).coerceAtMost(durationMs)

    fun deltaMs(dxPx: Float, widthPx: Int, durationMs: Long): Long =
        if (widthPx <= 0) 0 else (dxPx / widthPx * spanMs(durationMs)).toLong()

    /** 옮겨 갈 자리(0..길이). */
    fun target(fromMs: Long, deltaMs: Long, durationMs: Long): Long {
        val p = (fromMs + deltaMs).coerceAtLeast(0)
        return if (durationMs > 0) p.coerceAtMost(durationMs) else p
    }

    /** "+0:15 → 1:15": 실제로 움직이는 만큼과 도착하는 시각. */
    fun label(fromMs: Long, deltaMs: Long, durationMs: Long): String {
        val to = target(fromMs, deltaMs, durationMs)
        val moved = to - fromMs
        return (if (moved < 0) "-" else "+") + clock(abs(moved)) + " → " + clock(to)
    }
}

/** 화면을 위아래로 밀어 밝기·음량(0~1) 바꾸기. 화면 높이의 70%를 밀면 끝에서 끝까지. */
object LevelSwipe {
    fun next(start: Float, dyPx: Float, heightPx: Int): Float =
        if (heightPx <= 0) start else (start - dyPx / (heightPx * 0.7f)).coerceIn(0f, 1f)

    fun label(name: String, level: Float): String = "$name ${(level * 100).roundToInt()}%"
}

/** 구간 반복. 단추를 누를 때마다: 시작 정하기 → 끝 정하기 → 끄기. */
data class AbRepeat(val a: Long? = null, val b: Long? = null) {
    val active: Boolean get() = a != null && b != null

    fun press(positionMs: Long): AbRepeat = when {
        a == null -> AbRepeat(positionMs, null)
        // 끝이 시작보다 앞이거나 너무 가까우면(0.5초 미만) 시작을 다시 잡는다.
        b == null -> if (positionMs >= a + MIN_MS) AbRepeat(a, positionMs) else AbRepeat(positionMs, null)
        else -> AbRepeat()
    }

    /** 구간 밖이면 돌아갈 시작 자리, 구간 안이거나 반복이 꺼져 있으면 null. */
    fun loopTo(positionMs: Long): Long? {
        val start = a ?: return null
        val end = b ?: return null
        return if (positionMs >= end || positionMs < start - 300) start else null
    }

    fun label(): String = when {
        a == null -> "A-B"
        b == null -> "A ${clock(a)} ~"
        else -> "${clock(a)} ~ ${clock(b)}"
    }

    companion object {
        const val MIN_MS = 500L
    }
}

/** 동영상마다 마지막으로 본 자리. */
@Serializable
data class ResumeMark(val positionMs: Long, val durationMs: Long, val at: Long)

object ResumePlan {
    private const val HEAD_MS = 10_000L

    /** 다 본 것으로 치는 자리: 끝에서 10초 또는 길이의 3% 가운데 큰 쪽. */
    fun finished(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && positionMs >= durationMs - maxOf(HEAD_MS, durationMs * 3 / 100)

    /** 이어 볼 자리. 처음 10초 안이거나 거의 다 봤으면 null(처음부터). */
    fun startAt(mark: ResumeMark?): Long? {
        mark ?: return null
        if (mark.positionMs < HEAD_MS || finished(mark.positionMs, mark.durationMs)) return null
        return mark.positionMs
    }
}

@Serializable
data class ResumeBook(val marks: Map<String, ResumeMark> = emptyMap()) {
    /** 본 자리를 적는다. 다 봤거나 막 시작했으면 지우고, [max]개가 넘으면 오래된 것부터 버린다. */
    fun put(key: String, positionMs: Long, durationMs: Long, now: Long, max: Int = 300): ResumeBook {
        val mark = ResumeMark(positionMs, durationMs, now)
        val next = if (ResumePlan.startAt(mark) == null) marks - key else marks + (key to mark)
        if (next.size <= max) return ResumeBook(next)
        return ResumeBook(next.entries.sortedByDescending { it.value.at }.take(max).associate { it.key to it.value })
    }

    /** 얼마나 봤는지(0~1). 적힌 것이 없거나 길이를 모르면 null. */
    fun fraction(key: String): Float? {
        val m = marks[key] ?: return null
        return if (m.durationMs > 0) (m.positionMs.toFloat() / m.durationMs).coerceIn(0f, 1f) else null
    }

    fun encode(): String = JSON.encodeToString(serializer(), this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }
        fun decode(text: String?): ResumeBook =
            if (text.isNullOrBlank()) ResumeBook() else runCatching { JSON.decodeFromString(serializer(), text) }.getOrDefault(ResumeBook())
    }
}

/** 보는 동안만 자막 시각 밀기. [offsetMs]가 +면 자막이 그만큼 늦게 나온다. */
object SubtitleShift {
    fun lookupMs(positionMs: Long, offsetMs: Long): Long = positionMs - offsetMs

    fun label(offsetMs: Long): String {
        val s = "%.1f초".format(abs(offsetMs) / 1000.0)
        return when {
            offsetMs > 0 -> "+$s (늦게)"
            offsetMs < 0 -> "-$s (빠르게)"
            else -> s
        }
    }
}

/** 이 동영상으로 만든 자막 작업 찾기: 같은 주소 → 같은 이름. 끝난 작업, 그다음 새로 만든 작업을 먼저. */
object SubtitleMatch {
    fun find(uri: String, name: String, jobs: List<Job>): Job? {
        val best = compareByDescending<Job> { it.stage == Stage.DONE }.thenByDescending { it.createdAt }
        jobs.filter { it.sourceUri == uri }.sortedWith(best).firstOrNull()?.let { return it }
        if (name.isBlank()) return null
        return jobs.filter { it.displayName.equals(name, ignoreCase = true) }.sortedWith(best).firstOrNull()
    }
}

/** 기기에 있는 동영상 하나. */
data class LibraryVideo(val uri: String, val name: String, val folder: String, val durationMs: Long, val sizeBytes: Long, val addedAt: Long)

enum class LibrarySort(val label: String) { RECENT("최근 순"), NAME("이름 순"), SIZE("큰 순") }

object VideoLibrary {
    data class Folder(val name: String, val count: Int)

    fun folders(videos: List<LibraryVideo>): List<Folder> =
        videos.groupingBy { it.folder }.eachCount().map { Folder(it.key, it.value) }.sortedBy { it.name.lowercase() }

    /** [folder]가 null이면 모든 폴더. [query]는 이름에 들어 있는 글자(대소문자 무시). */
    fun shown(videos: List<LibraryVideo>, folder: String?, query: String, sort: LibrarySort): List<LibraryVideo> {
        val q = query.trim()
        val hit = videos.filter { (folder == null || it.folder == folder) && (q.isEmpty() || it.name.contains(q, ignoreCase = true)) }
        return when (sort) {
            LibrarySort.RECENT -> hit.sortedByDescending { it.addedAt }
            LibrarySort.NAME -> hit.sortedWith { x, y -> natural(x.name, y.name) }
            LibrarySort.SIZE -> hit.sortedByDescending { it.sizeBytes }
        }
    }

    private val PART = Regex("""\d+|\D+""")

    /** 이름 속 숫자를 수로 견준다(2 < 10). */
    private fun natural(a: String, b: String): Int {
        val x = PART.findAll(a.lowercase()).map { it.value }.toList()
        val y = PART.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]
            val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) {
                p.trimStart('0').let { pp -> q.trimStart('0').let { qq -> if (pp.length != qq.length) pp.length - qq.length else pp.compareTo(qq) } }
            } else p.compareTo(q)
            if (c != 0) return c
        }
        return x.size - y.size
    }
}
