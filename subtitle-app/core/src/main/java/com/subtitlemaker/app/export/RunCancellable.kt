package com.subtitlemaker.app.export

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

/** 내보내기 한 번의 결과. */
sealed interface ExportOutcome<out T> {
    data class Done<T>(val value: T) : ExportOutcome<T>
    data class Failed(val message: String) : ExportOutcome<Nothing>
    data object Cancelled : ExportOutcome<Nothing>
}

/**
 * [work]를 돌리되 [cancelled]가 돌아오면(사용자가 취소) 멈춘다. 성공·실패·사용자 취소는 결과로 돌려준다.
 * 부르는 쪽(작업자 자체)이 멈추는 중일 때만 취소를 다시 던진다: 그때는 맡긴 것을 대기열에 남겨 나중에 다시 한다.
 * (supervisorScope: 일반 scope에서는 [work]의 실패가 부르는 쪽까지 취소시켜, 결과를 기록하기도 전에 빠져나간다.)
 */
suspend fun <T> runCancellable(cancelled: suspend () -> Unit, work: suspend () -> T): ExportOutcome<T> = supervisorScope {
    val running = async { work() }
    val stop = launch {
        cancelled()
        running.cancel()
    }
    try {
        ExportOutcome.Done(running.await())
    } catch (e: CancellationException) {
        if (!isActive) throw e
        ExportOutcome.Cancelled
    } catch (e: Exception) {
        ExportOutcome.Failed(e.message ?: "동영상을 만들지 못했어요.")
    } finally {
        stop.cancel()
    }
}
