package com.subtitlemaker.desktop.ffmpeg

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 이 프로그램이 띄운 ffmpeg·ffprobe들. Windows에서는 프로그램이 끝나도 띄워 둔 프로세스가 저절로 끝나지 않아서
 * (창을 닫았는데 몇 시간짜리 인코딩이 뒤에서 계속 돈다), 여기 적어 두었다가 프로그램을 닫을 때 모두 끝낸다.
 */
object ChildProcesses {
    private val live: MutableSet<Process> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var closing = false

    init {
        // 창을 닫는 길이 아닌 다른 길로 끝날 때도 남기지 않는다. 끝나는 중에는 새로 띄우지도 않는다.
        Runtime.getRuntime().addShutdownHook(
            Thread({
                closing = true
                killAll(500)
            }, "end-ffmpeg"),
        )
    }

    /** [builder]를 실행하고 적어 둔다. */
    fun start(builder: ProcessBuilder): Process {
        if (closing) throw IOException("프로그램을 닫는 중이에요.")
        live.removeIf { !it.isAlive }
        val p = builder.start()
        live.add(p)
        if (closing) p.destroyForcibly()
        return p
    }

    /** 살아 있는 것을 모두 끝내고, 정말 끝날 때까지 최대 [waitMs] 기다린다(끝나야 쓰던 파일을 지울 수 있다). */
    fun killAll(waitMs: Long = 2000) {
        val all = live.toList()
        all.forEach { it.destroyForcibly() }
        val until = System.nanoTime() + waitMs * 1_000_000
        for (p in all) {
            try {
                p.waitFor((until - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        live.removeIf { !it.isAlive }
    }

    /** 지금 살아 있는 개수. */
    fun liveCount(): Int = live.count { it.isAlive }
}
