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
    /**
     * 다른 앱에서 넘겨받았는데 갤러리에 원본이 없는 사진이면 true. 이름을 바꾸는 대신 새 이름의 사본으로 저장한다.
     * 이때 [uri]는 넘겨받은 주소, [name]은 넘겨준 앱이 알려 준 이름, [folderKey]는 사본이 저장될 폴더([CopyFolder.KEY])다.
     */
    val copy: Boolean = false,
) {
    /** 목록을 최신순으로 늘어놓고 날짜별로 묶는 데 쓰는 시각(epoch ms): 촬영 시각, 없으면(스크린샷·내려받은 이미지) 수정 시각. */
    val shownMs: Long get() = takenMs ?: (modifiedSec * 1000)
}

/** 갤러리에 원본이 없는 사진의 사본을 두는 곳: 내장 저장소의 Pictures/사진 이름 정리. */
object CopyFolder {
    const val ALBUM = "사진 이름 정리"

    /** 저장소 안의 상대 경로. */
    const val PATH = "Pictures/$ALBUM/"

    /** [Photo.folderKey] 꼴의 열쇠. */
    const val KEY = "external_primary:$PATH"
}

/** 기기의 갤러리. 실제 구현은 MediaStore이고, 테스트에서는 메모리 구현으로 바꾼다. */
interface MediaGateway {
    /** 볼 수 있는 모든 사진, 최신순. */
    suspend fun listPhotos(): List<Photo>

    /** 지금 상태를 다시 읽는다. 지워졌거나 볼 수 없으면 null. */
    suspend fun find(uri: String): Photo?

    /**
     * 이 앱이 평소 볼 수 있는 갤러리 목록에서 번호가 [id]인 사진을 찾는다.
     * 다른 앱이 넘겨준 읽기 권한으로만 열리는 사진은 나오지 않는다.
     */
    suspend fun findById(id: Long): Photo?

    /** 그 폴더에 지금 있는 사진 이름들(소문자). */
    suspend fun namesInFolder(folderKey: String): Set<String>

    /** 이름을 바꾸고 실제로 붙은 이름을 돌려준다. 바꾸지 못하면 예외를 던진다. */
    suspend fun rename(uri: String, newName: String): String

    /** 파일 이름이 [name]인 사진들. [size](바이트)를 알면 크기도 같은 것만. 넘겨받은 사진의 원본을 찾는 데 쓴다. */
    suspend fun findByName(name: String, size: Long?): List<Photo>

    /**
     * [sourceUri]의 내용을 그대로 복사해 [CopyFolder]에 [name]으로 저장하고, 저장된 사진을 돌려준다.
     * 이미지가 아니면 [NotAnImage], 저장하지 못하면 다른 예외를 던진다. 실패하면 만들다 만 파일을 남기지 않는다.
     */
    suspend fun saveCopy(sourceUri: String, name: String): Photo
}

/** 이미지로 열리지 않는 파일. */
class NotAnImage : Exception("이미지가 아님")

/** AI에 보낼 수 있게 사진을 줄여서 읽어 온다. 원본은 건드리지 않는다. */
interface ImageSource {
    /** 열 수 없으면 [ImageUnreadable]. */
    suspend fun load(uri: String): EncodedImage
}

class ImageUnreadable(cause: Throwable? = null) : Exception("사진을 열 수 없음", cause)
