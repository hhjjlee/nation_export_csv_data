package com.subtitlemaker.app.export

import com.subtitlemaker.app.data.Stage

/** 설정의 "자막이 완성되면 자막 입힌 동영상도 자동으로 만들기". */
object AutoBurnIn {
    /** 방금 처리가 끝난 작업의 자막 입힌 동영상을 맡길지. 자막이 완성됐고 줄이 하나라도 있어야 한다. */
    fun shouldQueue(enabled: Boolean, stage: Stage, lines: Int): Boolean = enabled && stage == Stage.DONE && lines > 0
}
