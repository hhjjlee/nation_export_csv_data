package com.subtitlemaker.desktop.player

import java.util.concurrent.atomic.AtomicLong

/**
 * 미리보기 재생 위치를 재는 시계. 소리가 나오는 동안은 소리 장치가 실제로 내보낸 양([now]에 넘기는 값)으로 재고,
 * 소리가 먼저 끝나면([audioEnded]) 그 지점부터는 벽시계로 이어서 잰다. 소리가 영상보다 짧은(또는 소리 끝을 지난) 동영상에서
 * 소리 위치가 더 늘지 않아 화면이 멈춰 보이던 문제를 막는다.
 */
class PlaybackClock(private val nanoTime: () -> Long = System::nanoTime) {
    private val endedAtMs = AtomicLong(NOT_ENDED)
    private val endedWallNanos = AtomicLong(0)

    /** 소리가 끝났다고 한 번 표시한다(여러 번 불러도 처음 것만 쓴다). [positionMs]는 그때의 재생 위치. */
    fun audioEnded(positionMs: Long) {
        if (endedAtMs.compareAndSet(NOT_ENDED, positionMs)) endedWallNanos.set(nanoTime())
    }

    /** 지금 재생 위치(밀리초). [audioPositionMs]는 소리 장치 기준 위치(소리가 없거나 끝난 뒤면 무시된다). */
    fun now(audioPositionMs: Long): Long {
        val ended = endedAtMs.get()
        return if (ended == NOT_ENDED) audioPositionMs else ended + (nanoTime() - endedWallNanos.get()) / 1_000_000
    }

    private companion object {
        const val NOT_ENDED = Long.MIN_VALUE
    }
}
