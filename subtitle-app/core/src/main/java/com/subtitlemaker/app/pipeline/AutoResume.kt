package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.Stage

/**
 * 인터넷이 끊겨(또는 서버가 잠깐 안 돼) 실패한 작업을 연결이 돌아오면 저절로 이어서 한다.
 * 끝난 부분(받아쓴 조각·번역한 줄)은 남아 있으므로 거기서부터 계속한다. 끝없이 되풀이하지 않게 [MAX_TRIES]번까지만.
 */
object AutoResume {
    const val MAX_TRIES = 3

    fun shouldResume(stage: Stage, kind: ErrorKind?, triesSoFar: Int): Boolean =
        stage == Stage.FAILED && kind == ErrorKind.NETWORK && triesSoFar < MAX_TRIES
}
