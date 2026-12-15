package com.photorenamer.desktop.files

import java.nio.file.Path
import java.util.Locale

/** 윈도우가 받지 않거나, 받더라도 다른 프로그램에서 말썽이 되는 파일 이름을 가려낸다. */
object WindowsNames {
    /** 탐색기와 보통의 프로그램이 다룰 수 있는 전체 경로의 길이. */
    const val MAX_PATH_CHARS = 259

    private val RESERVED: Set<String> =
        setOf("CON", "PRN", "AUX", "NUL") + (1..9).map { "COM$it" } + (1..9).map { "LPT$it" }

    private const val ILLEGAL = "\\/:*?\"<>|"

    /** [folder] 안에서 [name]이라는 이름을 쓸 수 없으면 사용자에게 보일 이유, 쓸 수 있으면 null. */
    fun refusal(folder: Path, name: String): String? {
        if (name.isEmpty() || name == "." || name == "..") return "쓸 수 없는 이름이에요."
        // 구분 기호가 들어 있으면 다른 폴더를 가리킬 수 있다. 파일은 제자리에서 이름만 바뀌어야 한다.
        if (name.any { it in ILLEGAL || it.code < 0x20 }) return "파일 이름에 쓸 수 없는 글자가 들어 있어요."
        // 윈도우는 끝의 점과 공백을 말없이 떼어 버려서, 적은 이름과 다른 이름이 붙는다.
        if (name.endsWith('.') || name.endsWith(' ')) return "파일 이름은 점이나 공백으로 끝날 수 없어요."
        // 확장자가 붙어도(con.jpg) 장치 이름으로 읽힌다.
        if (name.substringBefore('.').trimEnd().uppercase(Locale.ROOT) in RESERVED) return "윈도우가 따로 쓰는 이름이라 붙일 수 없어요."
        if (folder.toAbsolutePath().resolve(name).toString().length > MAX_PATH_CHARS) {
            return "폴더 경로까지 합친 길이가 너무 길어요($MAX_PATH_CHARS 자까지). 이름을 줄여 주세요."
        }
        return null
    }
}
