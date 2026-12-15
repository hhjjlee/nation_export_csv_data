package com.photorenamer.desktop.shell

import com.photorenamer.desktop.store.JsonFiles
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 창을 하나만 띄운다. 처음 뜬 쪽이 [claim]으로 자리를 잡고, 나중에 뜬 쪽은 [handOver]로 자기가 받은 경로를 넘기고 끝낸다.
 * (탐색기 "보내기"로 사진을 보낼 때마다 새 창이 뜨지 않고 열려 있는 창이 받는다.)
 *
 * 자리는 [dir] 안의 잠금 파일로 잡는다. 앱이 죽으면 윈도우가 잠금을 풀어 주므로 지난 실행의 찌꺼기에 막히지 않는다.
 * 넘겨받는 통로는 이 PC 안에서만 닿는 주소(127.0.0.1)이고, [dir]의 파일에 적힌 열쇠를 아는 연결만 받는다.
 */
class SingleInstance(private val dir: Path) : Closeable {
    private var channel: FileChannel? = null
    private var lock: FileLock? = null
    private var server: ServerSocket? = null

    /** 자리를 잡는다. 이미 다른 창이 잡고 있으면 false. 잡았으면 그 뒤로 넘겨받는 경로마다 [onPaths]를 부른다(다른 스레드에서). */
    @Synchronized
    fun claim(onPaths: (List<String>) -> Unit): Boolean {
        if (lock != null) return true
        try {
            Files.createDirectories(dir)
            val ch = FileChannel.open(dir.resolve(LOCK_FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val held = try {
                ch.tryLock()
            } catch (e: OverlappingFileLockException) {
                null
            }
            if (held == null) {
                ch.close()
                return false
            }
            channel = ch
            lock = held
            val key = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val socket = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
            server = socket
            JsonFiles.write(dir.resolve(ADDRESS_FILE), "${socket.localPort}\n$key\n")
            Thread({ serve(socket, key, onPaths) }, "single-instance").apply { isDaemon = true }.start()
            return true
        } catch (e: IOException) {
            // 자리를 잡는 데 실패해도 앱은 떠야 한다. 이 창은 넘겨받지 못할 뿐이다.
            close()
            return false
        }
    }

    /** 이미 떠 있는 창에 [paths]를 넘긴다. 받아 줬으면 true. 떠 있는 창이 없거나 답이 없으면 false. */
    fun handOver(paths: List<String>): Boolean = try {
        val lines = Files.readAllLines(dir.resolve(ADDRESS_FILE))
        val port = lines[0].trim().toInt()
        val key = lines[1].trim()
        Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), TIMEOUT_MS)
            s.soTimeout = TIMEOUT_MS
            DataOutputStream(s.getOutputStream()).apply {
                writeUTF(key)
                writeInt(paths.size)
                paths.forEach(::writeUTF)
                flush()
            }
            DataInputStream(s.getInputStream()).readBoolean()
        }
    } catch (e: Exception) {
        false
    }

    private fun serve(socket: ServerSocket, key: String, onPaths: (List<String>) -> Unit) {
        while (!socket.isClosed) {
            try {
                socket.accept().use { s ->
                    s.soTimeout = TIMEOUT_MS
                    val input = DataInputStream(s.getInputStream())
                    val given = input.readUTF()
                    // 열쇠가 맞지 않는 연결은 아무것도 읽지 않고 끊는다.
                    if (!MessageDigest.isEqual(given.toByteArray(), key.toByteArray())) return@use
                    val count = input.readInt()
                    if (count !in 0..MAX_PATHS) return@use
                    val paths = List(count) { input.readUTF() }
                    DataOutputStream(s.getOutputStream()).apply {
                        writeBoolean(true)
                        flush()
                    }
                    onPaths(paths)
                }
            } catch (e: Exception) {
                // 잘못된 연결 하나가 통로를 닫지 않게 한다. 소켓이 닫혔으면 반복이 끝난다.
            }
        }
    }

    @Synchronized
    override fun close() {
        val held = lock != null
        quietly { server?.close() }
        if (held) quietly { Files.deleteIfExists(dir.resolve(ADDRESS_FILE)) }
        quietly { lock?.release() }
        quietly { channel?.close() }
        server = null
        lock = null
        channel = null
    }

    // 닫는 중에 하나가 실패해도 나머지는 닫는다.
    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            // 이미 닫혔거나 지워진 것이다.
        }
    }

    companion object {
        const val ADDRESS_FILE = "instance.address"
        private const val LOCK_FILE = "instance.lock"
        private const val KEY_BYTES = 24
        private const val BACKLOG = 8
        private const val TIMEOUT_MS = 2000
        private const val MAX_PATHS = 2000
    }
}
