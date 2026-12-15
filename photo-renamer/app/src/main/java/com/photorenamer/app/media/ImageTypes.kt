package com.photorenamer.app.media

import java.util.Locale

/** 이미지 파일의 확장자와 종류(MIME) 사이를 오간다. 시스템의 표가 모르는 경우를 대비한 최소한의 표다. */
object ImageTypes {
    private val BY_EXTENSION = linkedMapOf(
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "avif" to "image/avif",
        "bmp" to "image/bmp",
    )

    /** 점이 있든 없든, 확장자에 해당하는 이미지 종류. 모르면 null. */
    fun mimeOf(extension: String): String? = BY_EXTENSION[extension.removePrefix(".").lowercase(Locale.ROOT)]

    /** 이미지 종류에 붙일 확장자(점 포함). 이미지가 아니거나 모르는 종류면 null. */
    fun extensionOf(mime: String?): String? {
        val wanted = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        return BY_EXTENSION.entries.firstOrNull { it.value == wanted }?.let { "." + it.key }
    }
}
