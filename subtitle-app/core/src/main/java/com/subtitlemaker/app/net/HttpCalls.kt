package com.subtitlemaker.app.net

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request

/** 요청을 보내고 2xx면 본문을, 아니면 [ApiError]를 던진다. 코루틴이 취소되면 요청도 끊긴다. */
suspend fun OkHttpClient.executeForBody(request: Request): String = runInterruptible(Dispatchers.IO) {
    try {
        newCall(request).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) throw httpError(resp.code, resp.header("Retry-After"), body)
            body
        }
    } catch (e: ApiError) {
        throw e
    } catch (e: IOException) {
        throw ApiError.Network(e)
    }
}
