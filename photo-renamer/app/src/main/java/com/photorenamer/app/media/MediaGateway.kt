package com.photorenamer.app.media

import com.photorenamer.app.ai.EncodedImage

/** 갤러리의 사진 한 장. */
data class Photo(
    /** 사진을 가리키는 주소(content URI). 이름이 바뀌어도 그대로다. */
    val uri: String,
    /** 확장자를 포함한 지금 파일 이름. */
    val name: String,
    /** 같은 폴더인지 가리는 열쇠(저장소 이름 + 상대 경로). */
    val folderKey: String,
    /** 화면에 보여 줄 앨범 이름. */
    val albumName: String,
    /** 촬영 시각(epoch ms). 없으면 null. */
    val takenMs: Long?,
    /** 수정 시각(epoch 초). */
    val modifiedSec: Long,
    /** 갤러리에 추가된 시각(epoch 초). */
    val addedSec: Long,
) {
    /** 목록을 최신순으로 늘어놓고 날짜별로 묶는 데 쓰는 시각(epoch ms): 촬영 시각, 없으면(스크린샷·내려받은 이미지) 수정 시각. */
    val shownMs: Long get() = takenMs ?: (modifiedSec * 1000)
}

/** 기기의 갤러리. 실제 구현은 MediaStore이고, 테스트에서는 메모리 구현으로 바꾼다. */
interface MediaGateway {
    /** 볼 수 있는 모든 사진, 최신순. */
    suspend fun listPhotos(): List<Photo>

    /** 지금 상태를 다시 읽는다. 지워졌거나 볼 수 없으면 null. */
    suspend fun find(uri: String): Photo?

    /** 그 폴더에 지금 있는 사진 이름들(소문자). */
    suspend fun namesInFolder(folderKey: String): Set<String>

    /** 이름을 바꾸고 실제로 붙은 이름을 돌려준다. 바꾸지 못하면 예외를 던진다. */
    suspend fun rename(uri: String, newName: String): String
}

/** AI에 보낼 수 있게 사진을 줄여서 읽어 온다. 원본은 건드리지 않는다. */
interface ImageSource {
    /** 열 수 없으면 [ImageUnreadable]. */
    suspend fun load(uri: String): EncodedImage
}

class ImageUnreadable(cause: Throwable? = null) : Exception("사진을 열 수 없음", cause)
