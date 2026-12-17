package com.subtitlemaker.app.sync

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** 싱크 맞추기 화면에 보여 주는 글. */
object SyncText {
    /** "1.5초". 0이 아닌 시간은 0.1초보다 작아도 "0.1초"로 보여 준다. */
    fun seconds(ms: Long): String {
        val tenths = if (ms == 0L) 0 else maxOf(1, (abs(ms) / 100.0).roundToLong())
        return String.format(Locale.US, "%d.%d초", tenths / 10, tenths % 10)
    }

    /** 자막이 뜨는 때가 어느 쪽으로 얼마나 옮겨지는지. */
    fun delta(ms: Long): String = when {
        ms > 0 -> "${seconds(ms)} 늦게"
        ms < 0 -> "${seconds(ms)} 빠르게"
        else -> "그대로"
    }

    fun summary(result: SyncResult): String = if (result.changed > 0) {
        "자막 ${result.changed}줄의 시간을 말소리에 맞췄어요 (평균 ${seconds(result.averageMs)}, 가장 많이 ${seconds(result.maxMs)}). 마음에 안 들면 ‘되돌리기’를 누르세요."
    } else {
        "자동으로 고칠 곳을 찾지 못했어요. 영상을 틀어 놓고, 대사가 시작될 때 그 줄의 ◎ 단추를 눌러 직접 맞춰 보세요."
    }
}
