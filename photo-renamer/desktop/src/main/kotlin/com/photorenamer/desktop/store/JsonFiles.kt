package com.photorenamer.desktop.store

import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** 작은 데이터 파일을 안전하게 읽고 쓴다. */
object JsonFiles {
    /**
     * [file]을 읽어 [parse]한다. 파일이 없으면 null.
     * 파일은 있는데 읽지 못하면(잠겨 있거나 접근이 막힘) 예외가 나간다. 없는 것과 같이 다루면 그 내용을 모르는 채로 덮어쓰게 된다.
     * 내용이 깨져 있으면(비어 있는 것도 포함) 지우지 않고 `이름.bad`로 치워 둔 뒤 null을 준다. 앱은 빈 상태로 계속 뜬다.
     */
    fun <T> read(file: Path, parse: (String) -> T): T? {
        val text = try {
            String(Files.readAllBytes(file), Charsets.UTF_8)
        } catch (e: NoSuchFileException) {
            return null
        }
        return try {
            parse(text)
        } catch (e: Exception) {
            setAside(file)
            null
        }
    }

    /** 임시 파일에 다 쓴 뒤 바꿔치기한다. 쓰다가 꺼져도 원래 파일이 반쯤 쓰인 채로 남지 않는다. */
    fun write(file: Path, text: String) {
        file.parent?.let { Files.createDirectories(it) }
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.write(tmp, text.toByteArray(Charsets.UTF_8))
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** 읽지 못한 파일을 `이름.bad`로 치워 둔다. 덮어쓰기 전에 내용을 남겨 두기 위한 것이다. */
    fun keepAside(file: Path) = setAside(file)

    fun badCopyOf(file: Path): Path = file.resolveSibling(file.fileName.toString() + ".bad")

    private fun setAside(file: Path) {
        try {
            Files.move(file, badCopyOf(file), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            // 치우지 못해도 앱은 뜬다. 다음에 저장할 때 새 내용으로 바뀐다.
        }
    }
}
