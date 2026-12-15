package com.photorenamer.app.settings

import kotlinx.coroutines.flow.Flow

/** 설정과 API 키를 읽는 곳. 폰은 DataStore, PC는 파일로 구현한다. */
interface SettingsSource {
    val settings: Flow<AppSettings>

    /** 저장된 키. 없거나 풀 수 없으면 null. */
    suspend fun apiKey(t: ApiKeyType): String?
}
