package com.photorenamer.desktop.files

import java.nio.file.Path

/** 사진 파일 안에 적힌 정보. [takenMs]는 촬영 시각(epoch ms), [orientation]은 EXIF의 회전 값(1–8, 1이 바로 선 것). */
data class PhotoMeta(val takenMs: Long?, val orientation: Int = 1)

/** 사진 파일의 내용을 열어 [PhotoMeta]를 읽는다. 읽을 수 없어도 예외를 던지지 않고 기본값을 준다. */
fun interface PhotoMetaReader {
    fun read(file: Path): PhotoMeta
}
