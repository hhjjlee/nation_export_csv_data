package com.photorenamer.app.testing

import com.photorenamer.app.media.Photo
import com.photorenamer.app.share.SharedPhotoResolver

/** 넘겨받은 주소마다 정해 둔 답을 준다. 답이 없는 주소는 받을 수 없는 것(null)으로 친다. */
class FakeSharedResolver(private val answers: Map<String, Photo?>) : SharedPhotoResolver {
    val calls = mutableListOf<String>()

    /** 답하기 전에 할 일(기다리기·실패하기)을 끼워 넣는다. */
    var before: suspend (uri: String) -> Unit = {}

    override suspend fun resolve(sharedUri: String): Photo? {
        calls += sharedUri
        before(sharedUri)
        return answers[sharedUri]
    }
}
