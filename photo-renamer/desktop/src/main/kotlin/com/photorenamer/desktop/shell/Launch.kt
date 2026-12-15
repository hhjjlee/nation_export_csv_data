package com.photorenamer.desktop.shell

import com.photorenamer.desktop.files.FolderGateway.Source
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * 프로그램을 한 번 켰을 때 할 일을 정한다. 이미 떠 있는 창이 있으면 받은 것을 그 창에 넘겨주고 끝낸다.
 * 없으면 이 실행이 자리를 잡고, 그 뒤에 켜진 실행들이 넘겨주는 것을 [incoming]으로 받는다.
 * [onHandedOver]는 다른 실행이 넘겨줄 때마다(넘겨준 것이 없어도) 불린다. 창을 앞으로 가져오는 데 쓴다.
 */
class Launch(private val instance: SingleInstance, private val onHandedOver: () -> Unit = {}) {
    private val channel = Channel<Intake>(Channel.UNLIMITED)

    /** 창이 보여 줄 것들. 맨 처음 것은 이 실행이 받은 인자(없으면 지난번에 연 폴더)다. */
    val incoming: Flow<Intake> = channel.receiveAsFlow()

    /**
     * @param lastFolder 지난번에 연 폴더. 이 실행이 창을 띄우고, 받은 인자가 없을 때만 읽는다.
     * @return 이 실행이 창을 띄워야 하면 true. 떠 있는 창에 넘겨주었으면 false(그대로 끝내면 된다).
     */
    fun start(args: List<String>, lastFolder: () -> String? = { null }): Boolean {
        val paths = launchPaths(args)
        // 자리를 못 잡았는데 넘겨주지도 못했으면(떠 있던 창이 막 닫히는 중 등) 창을 따로 띄운다.
        if (!instance.claim(::receive) && instance.handOver(paths)) return false
        val given = intakeOfArgs(paths)
        channel.trySend(if (given.isNothing) reopen(lastFolder()) ?: given else given)
        return true
    }

    private fun receive(paths: List<String>) {
        // 창을 먼저 깨우고, 그다음에 보여 줄 것을 건넨다.
        onHandedOver()
        channel.trySend(intakeOfArgs(paths))
    }

    /** 지난번 폴더가 아직 있으면 다시 연다. 없어졌으면 조용히 빈 화면으로 시작한다. */
    private fun reopen(folder: String?): Intake? {
        val path = try {
            folder?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
        } catch (e: InvalidPathException) {
            null
        }
        return path?.takeIf { Files.isDirectory(it) }?.let { intakeOf(listOf(it)) }
    }
}

/** 보여 줄 것도, 알려 줄 것도 없는지(인자 없이 켠 경우). */
val Intake.isNothing: Boolean get() = source == Source.None && notice == null

/**
 * 실행 인자에서 경로만 골라 온전한 경로로 바꾼다. 옵션(`--`로 시작)과 경로가 될 수 없는 글은 버린다.
 * 넘겨받는 창은 다른 폴더에서 떠 있을 수 있으므로, 넘겨주기 전에 이 실행의 작업 폴더([cwd])를 기준으로 풀어 둔다.
 */
fun launchPaths(args: List<String>, cwd: Path = Path.of("").toAbsolutePath()): List<String> =
    args.filter { it.isNotBlank() && !it.startsWith("--") }.mapNotNull {
        try {
            cwd.resolve(it).normalize().toString()
        } catch (e: InvalidPathException) {
            null
        }
    }
