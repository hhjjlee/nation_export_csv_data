package com.subtitlemaker.app.net

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

object Http {
    /** 긴 오디오 업로드와 응답 생성을 기다릴 수 있게 읽기·쓰기 시간을 넉넉히 둔다. */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.MINUTES)
            .writeTimeout(5, TimeUnit.MINUTES)
            .build()
    }
}
