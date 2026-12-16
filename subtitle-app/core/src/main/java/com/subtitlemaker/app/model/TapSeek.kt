package com.subtitlemaker.app.model

/** 영상 왼쪽·오른쪽 두 번 탭 이동. 같은 쪽을 이어 누르면 이동량이 쌓인다(10초 → 20초 → 30초). */
class TapSeek(val stepMs: Long = 10_000, val windowMs: Long = 800) {
    private var lastAt = Long.MIN_VALUE
    private var lastForward = true
    private var total = 0L

    /** 한 번 탭할 때마다 부른다. 같은 방향으로 windowMs 안에 이어 누르면 누적한 이동량(±)을 돌려준다. 방향이 바뀌면 새로 센다. */
    fun onTap(forward: Boolean, nowMs: Long): Long {
        val continued = lastAt != Long.MIN_VALUE && forward == lastForward && nowMs - lastAt <= windowMs
        total = if (continued) total + step(forward) else step(forward)
        lastAt = nowMs
        lastForward = forward
        return total
    }

    private fun step(forward: Boolean) = if (forward) stepMs else -stepMs

    companion object {
        /** 이동한 위치를 0..duration 안으로. 길이를 모르면(≤0) 0 이상만. */
        fun clamp(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
            val p = (positionMs + deltaMs).coerceAtLeast(0)
            return if (durationMs > 0) p.coerceAtMost(durationMs) else p
        }
    }
}
