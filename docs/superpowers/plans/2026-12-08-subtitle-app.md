# 자막 번역기 안드로이드 앱 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 공유받은 동영상의 음성을 받아쓰고(Gemini/Groq/폰 내 whisper.cpp) 한국어로 번역(Gemini/Claude)해서 SRT·앱 내 재생/수정·이중 자막·자막 입힌 동영상을 만드는 개인용 안드로이드 앱.

**Architecture:** 작업 하나가 단계별 파이프라인으로 진행된다(사본 → PCM 추출 → 청크별 받아쓰기 → 묶음별 번역). 단계와 청크가 끝날 때마다 Room에 저장해서 WorkManager가 재시작돼도 이어서 처리한다. 받아쓰기와 번역 엔진은 `Transcriber`/`Translator` 인터페이스 뒤에 숨긴다. 핵심 로직(청크 분할, 타임스탬프 보정, 번역 묶음, 파이프라인)은 안드로이드에 의존하지 않는 순수 Kotlin으로 짜서 JVM 단위 테스트로 검증한다.

**Tech Stack:** Kotlin 2.5.0, AGP 9.5.3(내장 Kotlin), Gradle 9.9.3, Jetpack Compose(BOM 2026.12.00), Media3 1.11.1(ExoPlayer·Transformer), Room 2.8.5 + KSP 2.3.15, WorkManager 2.12.0, DataStore 1.3.0, OkHttp 5.5.1, kotlinx-serialization 1.13.0, coroutines 1.11.0, anthropic-java 3.18.0, whisper.cpp v1.9.6(JNI), JUnit 4.13.2, mockwebserver3 5.5.1.

**Spec:** `docs/superpowers/specs/2026-12-08-subtitle-app-design.md`

## Global Constraints

- 소스 루트: `subtitle-app/`. 패키지: `com.subtitlemaker.app`. 앱 이름: `자막 번역기`.
- 경로 약어: `P` = `subtitle-app/app/src/main/java/com/subtitlemaker/app`, `T` = `subtitle-app/app/src/test/java/com/subtitlemaker/app`.
- minSdk 26, compileSdk 37(`platforms;android-37.0`), targetSdk 36, ABI는 `arm64-v8a`만.
- 기본 엔진: 받아쓰기 **Gemini**, 번역 **Gemini**, Gemini 모델 기본값 `gemini-flash-latest`(받아쓰기·번역 각각 설정 가능). Claude 기본 모델은 `claude-opus-5-5`이고 선택지는 `claude-opus-5-5`/`claude-sonnet-5-5`/`claude-haiku-5-5`다. Groq 기본은 `https://api.groq.com/openai/v1/` + `whisper-large-v3-turbo`다.
- 청크 목표 길이: Gemini 180초(탐색 ±20초), Groq 600초(±30초), 폰 내 300초(±30초).
- 번역 묶음 80줄, 맥락 5줄.
- Claude 요청: beta messages, `fallbacks: "default"` + beta `server-side-fallback-2026-07-01`, `output_config.effort = low`, JSON 스키마 출력, 시스템 프롬프트 캐시. thinking 파라미터는 보내지 않는다.
- API 키는 Android Keystore AES-GCM으로 암호화해 DataStore에 저장한다. 로그에 키를 찍지 않는다. `allowBackup=false`.
- Release minify는 끈다(anthropic-java/Jackson이 리플렉션을 쓰기 때문).
- 서명키는 저장소에 커밋하지 않는다.
- 사용자에게 보이는 문구는 한국어다.

## Review Focus

1. **API 키 오류·할당량 초과·네트워크 끊김**이 처리 중간에 나도, 끝난 청크와 번역은 남아 있어야 하고 "다시 시도"하면 이어서 처리해야 한다. 401/403은 재시도하지 않고 "키 확인" 오류로 끝낸다 → Task 6(Retry), Task 10(PipelineRunner) 테스트.
2. **무음·음악 구간의 Whisper 환각**("Thank you for watching" 등)과 빈 텍스트 세그먼트는 버려야 한다. 기준은 `no_speech_prob > 0.6 && avg_logprob < -1.0`, 그리고 공백만 있는 텍스트다 → Task 6 테스트.
3. **Gemini 타임스탬프 이상치**를 바로잡아야 한다. end ≤ start, 청크 길이 초과, 음수, 순서 뒤바뀜, 앞 줄과의 겹침이 대상이다 → Task 6 `TimestampMergerTest`.
4. **오디오 트랙이 없는 영상이나 동영상이 아닌 공유**는 크래시 없이 한국어 안내로 끝나야 한다 → Task 4(`AudioTrackSelector`), Task 11(`ShareIntentParser`) 테스트.
5. **번역 응답의 엉뚱한·중복·빈 id와 누락**: 엉뚱한 것은 무시하고 누락분만 한 번 다시 요청한다. 그래도 빠지면 원문을 유지한다. 안전 필터로 막히면 묶음을 반으로 나눠 재시도한다 → Task 8 `TranslationBatcherTest`.

---

### Task 1: 빌드 환경 + 프로젝트 골격 + 자막 도메인/SRT

**Files:**
- Create: `subtitle-app/settings.gradle.kts`, `subtitle-app/build.gradle.kts`, `subtitle-app/gradle.properties`, `subtitle-app/gradle/libs.versions.toml`, `subtitle-app/gradlew` + `gradle/wrapper/*`, `subtitle-app/.gitignore`(`local.properties`, `build/`, `.gradle/`, `*.jks`)
- Create: `subtitle-app/app/build.gradle.kts`, `subtitle-app/app/src/main/AndroidManifest.xml`, `subtitle-app/app/src/main/res/values/strings.xml`
- Create: `P/MainActivity.kt`(빈 Compose 화면), `P/ui/theme/Theme.kt`
- Create: `P/model/Segment.kt`, `P/srt/Srt.kt`, `P/model/SegmentEdits.kt`, `P/model/SubtitleLookup.kt`
- Test: `T/srt/SrtTest.kt`, `T/model/SegmentEditsTest.kt`, `T/model/SubtitleLookupTest.kt`

**Interfaces:**
- Produces:
  - `data class Segment(val index: Int, val startMs: Long, val endMs: Long, val source: String, val korean: String? = null)`
  - `enum class SubtitleMode { KOREAN, DUAL, SOURCE }`
  - `fun Segment.displayText(mode: SubtitleMode): String`: KOREAN은 `korean ?: source`, DUAL은 `source + "\n" + korean`(korean이 null이면 source만), SOURCE는 `source`
  - `object Srt { fun timestamp(ms: Long): String; fun format(segments: List<Segment>, mode: SubtitleMode): String }`
  - `object SegmentEdits { fun shiftAll(s: List<Segment>, deltaMs: Long): List<Segment>; fun update(s: List<Segment>, index: Int, startMs: Long? = null, endMs: Long? = null, source: String? = null, korean: String? = null): List<Segment>; fun delete(s: List<Segment>, index: Int): List<Segment> }`
  - `object SubtitleLookup { fun at(sorted: List<Segment>, timeMs: Long): Segment? }`

- [ ] **Step 1: 안드로이드 SDK 설치**

```bash
mkdir -p ~/android-sdk/cmdline-tools && cd ~/android-sdk/cmdline-tools
curl -sSLo t.zip https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip && unzip -q t.zip && mv cmdline-tools latest && rm t.zip
yes | ~/android-sdk/cmdline-tools/latest/bin/sdkmanager --licenses >/dev/null
~/android-sdk/cmdline-tools/latest/bin/sdkmanager "platform-tools" "platforms;android-37.0" "build-tools;37.0.0" "ndk;31.0.16996043" "cmake;4.1.2"
```
Expected: `~/android-sdk/platforms/android-37.0/android.jar`가 생긴다.

- [ ] **Step 2: 골격 작성 + wrapper 생성**

- `/opt/gradle/bin/gradle wrapper --gradle-version 9.9.3`로 wrapper를 만든다.
- `local.properties`에 `sdk.dir=/root/android-sdk`를 쓴다(커밋하지 않음).
- version catalog에는 Tech Stack의 버전을 그대로 적는다. 플러그인은 `com.android.application` 9.5.3(내장 Kotlin), `org.jetbrains.kotlin.plugin.compose`·`org.jetbrains.kotlin.plugin.serialization` 2.5.0, `com.google.devtools.ksp` 2.3.15다.
- 매니페스트: `allowBackup="false"`, `INTERNET`, `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` 권한.

- [ ] **Step 3: 실패하는 테스트 작성**

```kotlin
// T/srt/SrtTest.kt
@Test fun timestamp_formats() {
    assertEquals("00:00:00,000", Srt.timestamp(0))
    assertEquals("01:02:03,045", Srt.timestamp(3_723_045))
}
@Test fun format_korean_dual_source() {
    val s = listOf(Segment(0, 1000, 2500, "Hello", "안녕"), Segment(1, 3000, 4000, "Bye", null))
    assertEquals("1\n00:00:01,000 --> 00:00:02,500\n안녕\n\n2\n00:00:03,000 --> 00:00:04,000\nBye\n\n",
        Srt.format(s, SubtitleMode.KOREAN))
    assertTrue(Srt.format(s, SubtitleMode.DUAL).contains("Hello\n안녕\n"))
    assertTrue(Srt.format(s, SubtitleMode.SOURCE).contains("\nHello\n"))
}
// T/model/SegmentEditsTest.kt
@Test fun shiftAll_clampsAtZero() {
    val r = SegmentEdits.shiftAll(listOf(Segment(0, 300, 900, "a")), -500)
    assertEquals(0, r[0].startMs); assertEquals(400, r[0].endMs)
}
@Test fun delete_reindexes() {
    val r = SegmentEdits.delete(listOf(Segment(0,0,1,"a"), Segment(1,2,3,"b"), Segment(2,4,5,"c")), 1)
    assertEquals(listOf(0, 1), r.map { it.index }); assertEquals("c", r[1].source)
}
@Test fun update_rejectsEndBeforeStart() {
    val r = SegmentEdits.update(listOf(Segment(0, 1000, 2000, "a")), 0, endMs = 500)
    assertEquals(2000, r[0].endMs)  // 무효한 수정은 무시
}
// T/model/SubtitleLookupTest.kt
@Test fun at_findsContainingSegment_orNull() {
    val s = listOf(Segment(0, 1000, 2000, "a"), Segment(1, 3000, 4000, "b"))
    assertEquals("a", SubtitleLookup.at(s, 1500)?.source)
    assertNull(SubtitleLookup.at(s, 2500))
    assertEquals("b", SubtitleLookup.at(s, 3000)?.source)
    assertNull(SubtitleLookup.at(s, 4000))  // end는 포함하지 않음
}
```

- [ ] **Step 4: 실패 확인** — Run: `cd subtitle-app && ./gradlew :app:testDebugUnitTest` → Expected: 컴파일 실패(unresolved reference)

- [ ] **Step 5: Interfaces의 함수들을 구현한다** (`SubtitleLookup.at`은 시작 시각 기준 이진 탐색)

- [ ] **Step 6: 통과 확인** — Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug` → Expected: `BUILD SUCCESSFUL`

- [ ] **Step 7: Commit** — `git add subtitle-app && git commit -m "feat(subtitle-app): 프로젝트 골격과 SRT/자막 편집 도메인"`

---

### Task 2: 순수 오디오 처리 (다운믹스·리샘플·WAV·청크 분할)

**Files:**
- Create: `P/audio/Pcm.kt`, `P/audio/StreamingResampler.kt`, `P/audio/Wav.kt`, `P/audio/PcmSource.kt`, `P/audio/Chunker.kt`
- Test: `T/audio/PcmTest.kt`, `T/audio/StreamingResamplerTest.kt`, `T/audio/WavTest.kt`, `T/audio/ChunkerTest.kt`

**Interfaces:**
- Produces:
  - `const val TARGET_RATE = 16_000`
  - `object Pcm { fun downmixToMono(interleaved: ShortArray, channels: Int): ShortArray; fun floatToShort(f: FloatArray): ShortArray; fun shortToFloat(s: ShortArray): FloatArray }`
  - `class StreamingResampler(fromRate: Int, toRate: Int) { fun process(input: ShortArray): ShortArray; fun flush(): ShortArray }`: 선형 보간이며, 블록 경계를 넘어 소수 위치를 이어 간다
  - `object Wav { fun wrap(pcm: ShortArray, sampleRate: Int = TARGET_RATE): ByteArray }`: 44바이트 PCM16 mono 헤더
  - `interface PcmSource { val sampleCount: Long; fun read(startSample: Long, count: Int): ShortArray }`
  - `class ArrayPcmSource(val samples: ShortArray) : PcmSource`
  - `data class ChunkRange(val startSample: Long, val endSample: Long) { val startMs: Long; val durationMs: Long }`
  - `object Chunker { fun plan(src: PcmSource, targetSec: Int, windowSec: Int, rate: Int = TARGET_RATE): List<ChunkRange> }`

- [ ] **Step 1: 실패하는 테스트 작성**

```kotlin
@Test fun downmix_averagesChannels() =
    assertArrayEquals(shortArrayOf(150, -50), Pcm.downmixToMono(shortArrayOf(100, 200, -100, 0), 2))
@Test fun resampler_48k_to_16k_lengthAndContinuity() {
    val r = StreamingResampler(48_000, 16_000)
    val out = r.process(ShortArray(4800) { 1000 }) + r.process(ShortArray(4800) { 1000 }) + r.flush()
    assertTrue(out.size in 3199..3201); assertTrue(out.all { it == 1000.toShort() })
}
@Test fun wav_headerFields() {
    val b = Wav.wrap(ShortArray(16_000))
    assertEquals("RIFF", String(b, 0, 4)); assertEquals(44 + 32_000, b.size)
    assertEquals(16_000, ByteBuffer.wrap(b, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int)
}
@Test fun chunker_cutsAtQuietPointNearTarget() {
    // 25초 소리, 가운데 21.0~21.5초만 무음 → 목표 20초 ±3초 창에서 21.0~21.5 사이에서 자른다
    val s = ShortArray(16_000 * 25) { i -> if (i in 16_000*21 until 16_000*21 + 8_000) 0 else 8000 }
    val c = Chunker.plan(ArrayPcmSource(s), targetSec = 20, windowSec = 3)
    assertEquals(2, c.size); assertTrue(c[0].endSample in 16_000L*21..16_000L*21 + 8_000)
    assertEquals(c[0].endSample, c[1].startSample); assertEquals(s.size.toLong(), c[1].endSample)
}
@Test fun chunker_shortAudio_singleChunk() =
    assertEquals(listOf(ChunkRange(0, 16_000)), Chunker.plan(ArrayPcmSource(ShortArray(16_000)), 180, 20))
```

- [ ] **Step 2: 실패 확인** — Run: `./gradlew :app:testDebugUnitTest --tests 'com.subtitlemaker.app.audio.*'` → Expected: 컴파일 실패

- [ ] **Step 3: 구현**

`Chunker.plan`의 알고리즘은 다음과 같다. `cursor = 0`에서 시작해 남은 길이가 `target + window`보다 길면 `[cursor+target-window, cursor+target+window]` 구간을 20ms 프레임으로 나눈다. 프레임 RMS가 가장 작은 프레임의 시작점에서 자르고 `cursor`를 옮긴다. 남은 부분은 마지막 청크가 된다. 같은 입력이면 항상 같은 결과가 나와야 한다(재개할 때 청크 계획을 다시 계산하기 때문).

- [ ] **Step 4: 통과 확인** — 같은 명령 → Expected: PASS

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): PCM 다운믹스·리샘플·WAV·무음 기준 청크 분할"`

---

### Task 3: 공통 네트워크 오류와 재시도

**Files:**
- Create: `P/net/ApiError.kt`, `P/net/Retry.kt`, `P/net/Http.kt`
- Test: `T/net/RetryTest.kt`

**Interfaces:**
- Produces:
  - `sealed class ApiError(msg: String, cause: Throwable? = null) : Exception(msg, cause)`: 하위 클래스는 `Auth(code: Int)`, `RateLimited(retryAfterMs: Long?)`, `Server(code: Int)`, `Blocked(reason: String)`, `Network(cause: Throwable)`, `BadResponse(detail: String)`
  - `fun httpError(code: Int, retryAfterHeader: String?, body: String): ApiError`: 401/403은 Auth, 429는 RateLimited, 5xx는 Server, 그 밖은 BadResponse
  - `suspend fun <T> withRetry(maxAttempts: Int = 4, baseDelayMs: Long = 2_000, sleep: suspend (Long) -> Unit = { delay(it) }, block: suspend () -> T): T`: RateLimited/Server/Network만 재시도한다. 대기 시간은 retryAfter가 있으면 그 값, 없으면 `base * 2^n`이다
  - `object Http { val client: OkHttpClient }`: connect 30초, read/write 5분

- [ ] **Step 1: 실패하는 테스트 작성**

```kotlin
@Test fun retries_rateLimited_thenSucceeds() = runTest {
    var n = 0; val waits = mutableListOf<Long>()
    val r = withRetry(sleep = { waits += it }) { if (++n < 3) throw ApiError.RateLimited(null) else "ok" }
    assertEquals("ok", r); assertEquals(listOf(2_000L, 4_000L), waits)
}
@Test fun auth_notRetried() = runTest {
    var n = 0
    assertThrows(ApiError.Auth::class.java) { runBlocking { withRetry(sleep = {}) { n++; throw ApiError.Auth(401) } } }
    assertEquals(1, n)
}
@Test fun gives_up_after_maxAttempts() = runTest {
    var n = 0
    assertThrows(ApiError.Server::class.java) { runBlocking { withRetry(sleep = {}) { n++; throw ApiError.Server(503) } } }
    assertEquals(4, n)
}
@Test fun httpError_mapping() {
    assertTrue(httpError(401, null, "") is ApiError.Auth)
    assertEquals(7_000L, (httpError(429, "7", "") as ApiError.RateLimited).retryAfterMs)
    assertTrue(httpError(500, null, "") is ApiError.Server)
}
```

- [ ] **Step 2~4: 실패 확인 → 구현 → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest --tests '*.net.*'`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): API 오류 분류와 지수 백오프 재시도"`

---

### Task 4: 오디오 추출기 (MediaExtractor/MediaCodec → 16kHz PCM 파일)

**Files:**
- Create: `P/audio/AudioTrackSelector.kt`, `P/audio/AudioExtractor.kt`, `P/audio/PcmFile.kt`
- Test: `T/audio/AudioTrackSelectorTest.kt`, `T/audio/PcmFileTest.kt`

**Interfaces:**
- Consumes: `Pcm`, `StreamingResampler`, `PcmSource`, `TARGET_RATE` (Task 2)
- Produces:
  - `object AudioTrackSelector { fun select(mimes: List<String?>): Int? }`: `audio/`로 시작하는 첫 트랙의 인덱스, 없으면 null
  - `class NoAudioTrackException : Exception()`
  - `class PcmFile(val file: File) : PcmSource`: 16비트 LE mono 원시 파일, `RandomAccessFile`로 읽는다
  - `class AudioExtractor(private val context: Context) { suspend fun extract(video: File, out: File, onProgress: (Float) -> Unit): PcmFile }`: 디코더 출력의 PCM 인코딩(16비트/float)과 채널 수를 반영해 mono로 다운믹스하고 16kHz로 리샘플한 뒤 `out`에 스트리밍 기록한다. `.part`에 먼저 쓰고 rename한다

- [ ] **Step 1: 실패하는 테스트 작성**

```kotlin
@Test fun select_firstAudioTrack() = assertEquals(1, AudioTrackSelector.select(listOf("video/avc", "audio/mp4a-latm", "audio/opus")))
@Test fun select_noAudio_null() = assertNull(AudioTrackSelector.select(listOf("video/avc", null)))
@Test fun pcmFile_readsRange(@get:Rule val tmp: TemporaryFolder) {
    val f = tmp.newFile(); f.writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(1).putShort(2).putShort(3).putShort(4).array())
    val p = PcmFile(f); assertEquals(4L, p.sampleCount); assertArrayEquals(shortArrayOf(2, 3), p.read(1, 2))
}
```

- [ ] **Step 2~4: 실패 확인 → 구현 → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest --tests '*.audio.*' :app:compileDebugKotlin`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): 동영상 오디오를 16kHz mono PCM으로 추출"`

---

### Task 5: Gemini REST 클라이언트

**Files:**
- Create: `P/gemini/GeminiDtos.kt`, `P/gemini/GeminiClient.kt`, `P/model/TokenUsage.kt`
- Test: `T/gemini/GeminiClientTest.kt`

**Interfaces:**
- Consumes: `ApiError`, `httpError`, `Http.client` (Task 3)
- Produces:
  - `sealed interface GeminiPart { data class Text(val text: String); data class InlineData(val mimeType: String, val base64: String) }`
  - `data class TokenUsage(val input: Long, val output: Long) { operator fun plus(o: TokenUsage): TokenUsage }`: `P/model/TokenUsage.kt`에 둔다
  - `data class GeminiResult(val text: String, val usage: TokenUsage)`
  - `data class GeminiModelInfo(val id: String, val displayName: String)`
  - `class GeminiClient(apiKey: String, http: OkHttpClient = Http.client, baseUrl: HttpUrl = "https://generativelanguage.googleapis.com/".toHttpUrl()) { suspend fun generateJson(model: String, systemInstruction: String, parts: List<GeminiPart>, jsonSchema: JsonObject): GeminiResult; suspend fun listModels(): List<GeminiModelInfo> }`
- 와이어 형식(Discovery v1beta로 확인함):
  - 요청: `POST v1beta/models/{model}:generateContent`, 헤더 `x-goog-api-key`. 본문은 `{"systemInstruction":{"parts":[{"text":…}]},"contents":[{"role":"user","parts":[{"text":…}|{"inlineData":{"mimeType":…,"data":…}}]}],"generationConfig":{"responseMimeType":"application/json","responseJsonSchema":{…}}}`
  - 응답: `candidates[0].content.parts[*].text`(`thought:true`인 부분은 제외), `candidates[0].finishReason`, `promptFeedback.blockReason`, `usageMetadata.promptTokenCount`/`candidatesTokenCount`(+`thoughtsTokenCount`는 출력에 합산)
  - `listModels`: `GET v1beta/models?pageSize=1000`(`nextPageToken`으로 페이징). `supportedGenerationMethods`에 `generateContent`가 있고 `name`이 `models/gemini`로 시작하는 것만 남기고, `models/` 접두어를 뗀다
  - 차단: `promptFeedback.blockReason`이 있거나, finishReason이 `SAFETY`/`PROHIBITED_CONTENT`/`BLOCKLIST`/`SPII`/`RECITATION`이거나, 텍스트가 비어 있으면 `ApiError.Blocked`다

- [ ] **Step 1: 실패하는 테스트 작성** (MockWebServer)

```kotlin
@Test fun generateJson_sendsKeyHeaderAndSchema_parsesTextAndUsage() = runTest {
    server.enqueue(MockResponse.Builder().body("""{"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"{\"a\":1}"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"thoughtsTokenCount":2}}""").build())
    val r = client.generateJson("gemini-flash-latest", "sys", listOf(GeminiPart.Text("hi")), buildJsonObject { put("type", "object") })
    assertEquals("{\"a\":1}", r.text); assertEquals(TokenUsage(10, 7), r.usage)
    val req = server.takeRequest()
    assertEquals("/v1beta/models/gemini-flash-latest:generateContent", req.url.encodedPath)
    assertEquals("KEY", req.headers["x-goog-api-key"])
    assertTrue(req.body!!.utf8().contains("\"responseJsonSchema\""))
}
@Test fun safetyFinish_throwsBlocked() = runTest {
    server.enqueue(MockResponse.Builder().body("""{"candidates":[{"finishReason":"SAFETY"}]}""").build())
    assertThrows(ApiError.Blocked::class.java) { runBlocking { client.generateJson("m", "s", emptyList(), JsonObject(emptyMap())) } }
}
@Test fun http403_throwsAuth() = runTest { /* code(403) → ApiError.Auth */ }
@Test fun listModels_filtersAndStripsPrefix() = runTest {
    server.enqueue(MockResponse.Builder().body("""{"models":[{"name":"models/gemini-x-flash","displayName":"X","supportedGenerationMethods":["generateContent"]},{"name":"models/embedding-1","supportedGenerationMethods":["embedContent"]}]}""").build())
    assertEquals(listOf(GeminiModelInfo("gemini-x-flash", "X")), client.listModels())
}
```

- [ ] **Step 2~4: 실패 확인 → 구현(kotlinx.serialization `JsonObject`로 조립·파싱하고 `ignoreUnknownKeys`) → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest --tests '*.gemini.*'`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): Gemini generateContent/models.list REST 클라이언트"`

---

### Task 6: 받아쓰기 엔진 — 인터페이스, 타임스탬프 보정, Gemini, Groq

**Files:**
- Create: `P/transcribe/Transcriber.kt`, `P/transcribe/TimestampMerger.kt`, `P/transcribe/LanguageCodes.kt`, `P/transcribe/GeminiTranscriber.kt`, `P/transcribe/GroqTranscriber.kt`
- Test: `T/transcribe/TimestampMergerTest.kt`, `T/transcribe/LanguageCodesTest.kt`, `T/transcribe/GeminiTranscriberTest.kt`, `T/transcribe/GroqTranscriberTest.kt`

**Interfaces:**
- Consumes: `Wav.wrap`, `TARGET_RATE` (Task 2), `withRetry`, `ApiError`, `httpError` (Task 3), `GeminiClient`, `GeminiPart` (Task 5)
- Produces:
  - `enum class TranscriberId { GEMINI, GROQ, LOCAL }`
  - `data class TranscriptPiece(val startMs: Long, val endMs: Long, val text: String)`
  - `data class ChunkTranscript(val pieces: List<TranscriptPiece>, val language: String?)`: 시간은 청크 기준
  - `interface Transcriber { val chunkTargetSec: Int; val chunkWindowSec: Int; suspend fun transcribeChunk(pcm: ShortArray, languageHint: String?): ChunkTranscript }`
  - `object TimestampMerger { fun sanitize(pieces: List<TranscriptPiece>, chunkDurationMs: Long): List<TranscriptPiece>; fun offset(pieces: List<TranscriptPiece>, chunkStartMs: Long): List<TranscriptPiece> }`
  - `object LanguageCodes { fun normalize(raw: String?): String? }`: "english"→"en", "Korean"→"ko", 두 글자 코드는 소문자로 통과, 모르는 값은 null. 일본어·중국어·스페인어·프랑스어·독일어·러시아어·베트남어·태국어·인도네시아어·포르투갈어·이탈리아어·아랍어·힌디어 이름을 매핑한다
  - `class GeminiTranscriber(client: GeminiClient, model: String) : Transcriber`: chunkTargetSec 180, window 20
  - `class GroqTranscriber(apiKey: String, baseUrl: HttpUrl, model: String, http: OkHttpClient = Http.client) : Transcriber`: 600, 30
- `sanitize` 규칙: 텍스트를 trim하고 빈 것은 버린다. 시각을 `[0, chunkDurationMs]`로 자른다. `end <= start`이면 `end = min(start + 1500, chunkDurationMs)`로 하고, 그래도 같으면 버린다. start 기준으로 정렬한다. 앞 줄의 end가 다음 줄의 start보다 크면 앞 줄의 end를 다음 줄의 start로 줄인다.
- Gemini 받아쓰기 프롬프트(정확한 문구):

```
Transcribe the speech in this audio clip verbatim, in the original spoken language. Do not translate.
The clip is {DURATION} seconds long. Split the transcript into subtitle segments of one sentence or at most about 7 seconds each.
For each segment give "start" and "end" in seconds (decimals allowed) measured from the beginning of this clip, and the "text".
Skip silence, instrumental music and non-speech sounds. If there is no speech, return an empty "segments" list.
Return "language" as the ISO 639-1 code of the main spoken language.
```
  `languageHint`가 있으면 `The spoken language is {hint}.`를 덧붙인다. 스키마는 `{"type":"object","properties":{"language":{"type":"string"},"segments":{"type":"array","items":{"type":"object","properties":{"start":{"type":"number"},"end":{"type":"number"},"text":{"type":"string"}},"required":["start","end","text"]}}},"required":["language","segments"]}`이고, 오디오는 `InlineData("audio/wav", base64(Wav.wrap(pcm)))`로 보낸다.
- Groq: multipart `POST {baseUrl}audio/transcriptions`. 필드는 `file`(chunk.wav, audio/wav), `model`, `response_format=verbose_json`, `timestamp_granularities[]=segment`, 그리고 hint가 있으면 `language`다. 헤더는 `Authorization: Bearer`다. `segments[].start/end`는 초 단위 실수다. 환각 필터는 `no_speech_prob > 0.6 && avg_logprob < -1.0`이면 버리는 것이다.
- 두 엔진 모두 호출을 `withRetry`로 감싸고, 결과에 `sanitize(…, pcm.size*1000L/TARGET_RATE)`를 적용해 돌려준다.

- [ ] **Step 1: 실패하는 테스트 작성**

```kotlin
// TimestampMergerTest
@Test fun sanitize_fixesInvertedClampsSortsAndOverlaps() {
    val r = TimestampMerger.sanitize(listOf(
        TranscriptPiece(5000, 4000, "inverted"), TranscriptPiece(-200, 1000, " first "),
        TranscriptPiece(900, 2000, "overlap"), TranscriptPiece(9000, 99_000, "tail"), TranscriptPiece(3000, 3500, "   ")), 10_000)
    assertEquals(listOf(TranscriptPiece(0, 900, "first"), TranscriptPiece(900, 2000, "overlap"),
        TranscriptPiece(5000, 6500, "inverted"), TranscriptPiece(9000, 10_000, "tail")), r)
}
@Test fun offset_addsChunkStart() =
    assertEquals(listOf(TranscriptPiece(180_500, 181_000, "a")), TimestampMerger.offset(listOf(TranscriptPiece(500, 1000, "a")), 180_000))
// LanguageCodesTest
@Test fun normalize() { assertEquals("en", LanguageCodes.normalize("english")); assertEquals("ko", LanguageCodes.normalize("KO")); assertNull(LanguageCodes.normalize("klingon")) }
// GeminiTranscriberTest (MockWebServer, Gemini 응답 text에 JSON)
@Test fun parsesSecondsToMs_andSanitizes() = runTest {
    enqueueGeminiText("""{"language":"en","segments":[{"start":1.25,"end":3.5,"text":"Hi"},{"start":4,"end":3,"text":"x"}]}""")
    val t = GeminiTranscriber(client, "gemini-flash-latest").transcribeChunk(ShortArray(16_000 * 10), null)
    assertEquals("en", t.language); assertEquals(TranscriptPiece(1250, 3500, "Hi"), t.pieces[0]); assertEquals(TranscriptPiece(4000, 5500, "x"), t.pieces[1])
    assertTrue(server.takeRequest().body!!.utf8().contains("audio/wav"))
}
// GroqTranscriberTest
@Test fun dropsHallucinatedSilence_andNormalizesLanguage() = runTest {
    server.enqueue(MockResponse.Builder().body("""{"language":"english","segments":[{"start":0.0,"end":2.0,"text":" Hello","no_speech_prob":0.1,"avg_logprob":-0.2},{"start":2.0,"end":5.0,"text":" Thank you for watching","no_speech_prob":0.9,"avg_logprob":-1.4}]}""").build())
    val t = groq.transcribeChunk(ShortArray(16_000 * 6), null)
    assertEquals(listOf(TranscriptPiece(0, 2000, "Hello")), t.pieces); assertEquals("en", t.language)
    val body = server.takeRequest().body!!.utf8(); assertTrue(body.contains("verbose_json")); assertTrue(body.contains("whisper-large-v3-turbo"))
}
@Test fun groq401_throwsAuth() = runTest { /* code(401) → ApiError.Auth, 재시도 없음(요청 1회) */ }
```

- [ ] **Step 2~4: 실패 확인 → 구현 → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest --tests '*.transcribe.*'`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): Gemini·Groq 받아쓰기와 타임스탬프 보정"`

---

### Task 7: 폰 내 받아쓰기 (whisper.cpp JNI + 모델 다운로드)

**Files:**
- Create: git submodule `subtitle-app/app/src/main/cpp/whisper.cpp`(태그 `v1.9.6`), `subtitle-app/app/src/main/cpp/CMakeLists.txt`, `subtitle-app/app/src/main/cpp/whisper_jni.cpp`
- Create: `P/transcribe/WhisperNative.kt`, `P/transcribe/LocalWhisperTranscriber.kt`, `P/transcribe/WhisperModelManager.kt`
- Modify: `subtitle-app/app/build.gradle.kts`(`externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "4.1.2" } }`, `ndkVersion = "31.0.16996043"`, `abiFilters += "arm64-v8a"`)
- Test: `T/transcribe/WhisperModelManagerTest.kt`

**Interfaces:**
- Consumes: `Transcriber`, `ChunkTranscript`, `TranscriptPiece`, `TimestampMerger`, `LanguageCodes` (Task 6), `Pcm.shortToFloat` (Task 2)
- Produces:
  - `enum class WhisperModel(val fileName: String, val approxBytes: Long) { BASE("ggml-base.bin", 148_000_000), SMALL("ggml-small.bin", 488_000_000) }`
  - `class WhisperModelManager(dir: File, http: OkHttpClient = Http.client, baseUrl: HttpUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/".toHttpUrl()) { fun file(m: WhisperModel): File; fun isDownloaded(m: WhisperModel): Boolean; suspend fun download(m: WhisperModel, onProgress: (Float) -> Unit); fun delete(m: WhisperModel) }`: `.part`에 받은 뒤 rename한다. 크기가 `approxBytes`의 90% 미만이면 실패로 본다
  - `object WhisperNative { external fun init(modelPath: String): Long; external fun full(ctx: Long, samples: FloatArray, language: String?, threads: Int): Int; external fun segmentCount(ctx: Long): Int; external fun segmentT0(ctx: Long, i: Int): Long; external fun segmentT1(ctx: Long, i: Int): Long; external fun segmentText(ctx: Long, i: Int): String; external fun detectedLanguage(ctx: Long): String; external fun free(ctx: Long) }`: t0/t1은 10ms 단위(whisper.cpp 규약)다. 라이브러리 이름은 `subtitle_whisper`다
  - `class LocalWhisperTranscriber(modelFile: File) : Transcriber, Closeable`: 300초, window 30. `language == null`이면 `"auto"`, 스레드 수는 `min(4, availableProcessors)`다
  - `class LocalModelMissingException : Exception()`: 모델 파일이 없을 때 던진다
- CMake: `whisper.cpp/examples/whisper.android`의 CMake 설정을 따른다. `WHISPER_BUILD_TESTS/EXAMPLES OFF`, `GGML_OPENMP OFF`이고, `-O3`로 `subtitle_whisper` 공유 라이브러리를 만든다.

- [ ] **Step 1: 서브모듈 추가** — `git submodule add https://github.com/ggml-org/whisper.cpp subtitle-app/app/src/main/cpp/whisper.cpp && git -C subtitle-app/app/src/main/cpp/whisper.cpp checkout v1.9.6`

- [ ] **Step 2: 실패하는 테스트 작성**

```kotlin
@Test fun download_writesFile_andReportsProgress() = runTest {
    server.enqueue(MockResponse.Builder().body(Buffer().write(ByteArray(1000))).build())
    val m = WhisperModelManager(tmp.root, baseUrl = server.url("/"), minBytesOverride = 900)
    val p = mutableListOf<Float>(); m.download(WhisperModel.BASE) { p += it }
    assertTrue(m.isDownloaded(WhisperModel.BASE)); assertEquals(1f, p.last()); assertEquals("/ggml-base.bin", server.takeRequest().url.encodedPath)
}
@Test fun truncatedDownload_failsAndLeavesNoFile() = runTest { /* 본문 100바이트 → 예외, isDownloaded false, .part 삭제 */ }
```
(테스트를 위해 생성자에 `minBytesOverride: Long? = null`을 추가한다)

- [ ] **Step 3~4: 실패 확인 → 구현 → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest --tests '*WhisperModelManager*' :app:assembleDebug`. Expected: PASS이고, APK 안에 `lib/arm64-v8a/libsubtitle_whisper.so`가 있다(`unzip -l app/build/outputs/apk/debug/app-debug.apk | grep subtitle_whisper`).

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): whisper.cpp JNI 폰 내 받아쓰기와 모델 다운로드"`

---

### Task 8: 번역 — 묶음 처리, Gemini·Claude 번역기

**Files:**
- Create: `P/translate/Translator.kt`, `P/translate/TranslationPrompt.kt`, `P/translate/TranslationBatcher.kt`, `P/translate/GeminiTranslator.kt`, `P/translate/ClaudeTranslator.kt`, `P/translate/Pricing.kt`
- Test: `T/translate/TranslationBatcherTest.kt`, `T/translate/TranslationPromptTest.kt`, `T/translate/GeminiTranslatorTest.kt`, `T/translate/ClaudeTranslatorTest.kt`

**Interfaces:**
- Consumes: `Segment` (Task 1), `TokenUsage`, `GeminiClient` (Task 5), `withRetry`, `ApiError` (Task 3)
- Produces:
  - `enum class TranslatorId { GEMINI, CLAUDE }`
  - `data class TranslationLine(val id: Int, val text: String)`, `data class ContextLine(val id: Int, val source: String, val ko: String)`
  - `data class TranslationResult(val byId: Map<Int, String>, val usage: TokenUsage)`
  - `interface Translator { suspend fun translate(lines: List<TranslationLine>, context: List<ContextLine>): TranslationResult }`
  - `object TranslationPrompt { val SYSTEM: String; val SCHEMA_JSON: String; fun userMessage(lines: List<TranslationLine>, context: List<ContextLine>): String; fun parse(json: String, expected: Set<Int>): Map<Int, String> }`: `parse`는 expected에 없는 id, 빈 문자열, 중복(첫 값만 사용)을 버린다
  - `object TranslationBatcher { suspend fun translateAll(segments: List<Segment>, translator: Translator, batchSize: Int = 80, contextLines: Int = 5, onBatch: suspend (Map<Int, String>, TokenUsage) -> Unit): Unit }`: `korean == null`인 것만 보낸다. 누락 id는 한 번 다시 요청한다. `ApiError.Blocked`가 나면 묶음을 반으로 나눠 재귀하고, 1줄짜리가 막히면 건너뛴다(korean null 유지). 맥락은 바로 앞 묶음에서 번역된 마지막 5줄이다
  - `class GeminiTranslator(client: GeminiClient, model: String) : Translator`
  - `class ClaudeTranslator(apiKey: String, model: String, baseUrl: String? = null) : Translator`
  - `object Pricing { fun claudeUsd(model: String, u: TokenUsage): Double? }`: opus-5-5 $4/$20, sonnet-5-5 $2/$10, haiku-5-5 $0.10/$0.50(1M 토큰당). Gemini는 null이다(토큰 수만 표시)
- `TranslationPrompt.SYSTEM`(정확한 문구):

```
You are a professional subtitle translator. Translate each subtitle line into natural, colloquial Korean for on-screen subtitles.
Rules:
- Return exactly one translation for every id in "lines". Never merge, split, skip or reorder lines.
- Keep each line short and easy to read quickly; drop filler words when needed.
- Choose 존댓말 or 반말 from the relationship between speakers and keep it consistent.
- Write names and proper nouns the same way every time.
- If a line is already Korean, return it unchanged.
- "context" lines are earlier lines given for reference only; do not return them.
```
- 사용자 메시지: `{"context":[{"id":..,"source":..,"ko":..}],"lines":[{"id":..,"text":..}]}`. 스키마는 `{"type":"object","properties":{"items":{"type":"array","items":{"type":"object","properties":{"id":{"type":"integer"},"ko":{"type":"string"}},"required":["id","ko"],"additionalProperties":false}}},"required":["items"],"additionalProperties":false}`다.
- Claude 요청(beta messages): `.model(model)`, `.maxTokens(16000L)`, `.systemOfTextBlockParams(SYSTEM + cacheControl ephemeral)`, `.addUserMessage(userMessage)`, `.outputConfig(BetaOutputConfig: effort LOW + JSON 스키마 format)`, `.fallbacksDefault()`, `.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)`. `stop_reason == refusal`이면 `ApiError.Blocked`로 바꾼다. SDK 예외는 `ApiError`로 매핑한다(401→Auth, 429→RateLimited, 5xx→Server, IO→Network). 정확한 빌더 메서드 이름은 컴파일러 오류를 보며 맞춘다(Claude API 스킬의 Java 가이드).

- [ ] **Step 1: 실패하는 테스트 작성**

```kotlin
// TranslationPromptTest
@Test fun parse_ignoresUnknownDuplicateAndBlank() =
    assertEquals(mapOf(1 to "가", 2 to "나"), TranslationPrompt.parse("""{"items":[{"id":1,"ko":"가"},{"id":1,"ko":"X"},{"id":2,"ko":"나"},{"id":3,"ko":""},{"id":99,"ko":"Y"}]}""", setOf(1, 2, 3)))
// TranslationBatcherTest (FakeTranslator: 스크립트된 응답과 호출 기록)
@Test fun missingIds_retriedOnceOnlyForMissing() = runTest {
    val fake = FakeTranslator(responses = listOf(mapOf(0 to "a"), mapOf(1 to "b")))
    val got = mutableMapOf<Int, String>()
    TranslationBatcher.translateAll(segs(2), fake, onBatch = { m, _ -> got += m })
    assertEquals(mapOf(0 to "a", 1 to "b"), got); assertEquals(listOf(listOf(0, 1), listOf(1)), fake.calls.map { c -> c.map { it.id } })
}
@Test fun stillMissingAfterRetry_leftNull() = runTest { /* 두 번 모두 id 1 누락 → got에 1 없음, 호출 2회 */ }
@Test fun blocked_splitsBatchInHalf() = runTest {
    val fake = FakeTranslator(blockWhenContains = 2)  // id 2가 들어 있으면 Blocked
    val got = mutableMapOf<Int, String>()
    TranslationBatcher.translateAll(segs(4), fake, batchSize = 4, onBatch = { m, _ -> got += m })
    assertEquals(setOf(0, 1, 3), got.keys)
}
@Test fun onlyUntranslated_sent_andContextFromPreviousBatch() = runTest { /* korean 있는 줄은 보내지 않음, 2번째 묶음 context = 1번째 묶음 마지막 5줄 */ }
// GeminiTranslatorTest: MockWebServer 응답 text에 items JSON → byId·usage 검증, 요청에 SYSTEM 일부 포함
// ClaudeTranslatorTest: MockWebServer로 /v1/messages 응답
@Test fun claude_requestHasFallbackEffortAndSchema() = runTest {
    server.enqueue(MockResponse.Builder().addHeader("content-type", "application/json").body("""{"id":"m","type":"message","role":"assistant","model":"claude-opus-5-5","content":[{"type":"text","text":"{\"items\":[{\"id\":0,\"ko\":\"안녕\"}]}"}],"stop_reason":"end_turn","stop_sequence":null,"usage":{"input_tokens":12,"output_tokens":4}}""").build())
    val r = ClaudeTranslator("k", "claude-opus-5-5", server.url("/").toString()).translate(listOf(TranslationLine(0, "Hi")), emptyList())
    assertEquals(mapOf(0 to "안녕"), r.byId); assertEquals(TokenUsage(12, 4), r.usage)
    val req = server.takeRequest(); val body = req.body!!.utf8()
    assertTrue(body.contains("\"fallbacks\":\"default\"")); assertTrue(body.contains("\"effort\":\"low\"")); assertTrue(body.contains("\"claude-opus-5-5\""))
    assertTrue(req.headers["anthropic-beta"]!!.contains("server-side-fallback-2026-07-01"))
}
@Test fun claude_refusal_throwsBlocked() = runTest { /* stop_reason "refusal" → ApiError.Blocked */ }
@Test fun pricing_opus() = assertEquals(0.024, Pricing.claudeUsd("claude-opus-5-5", TokenUsage(1000, 1000))!!, 1e-9)
```

- [ ] **Step 2~4: 실패 확인 → 구현 → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest --tests '*.translate.*'`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): 묶음 번역과 Gemini·Claude 번역기"`

---

### Task 9: 저장소 — 작업/세그먼트 DB와 암호화된 설정

**Files:**
- Create: `P/data/Job.kt`, `P/data/JobStore.kt`, `P/data/AppDatabase.kt`(엔티티·DAO 포함), `P/data/RoomJobStore.kt`
- Create: `P/settings/AppSettings.kt`, `P/settings/SecretCipher.kt`(`KeystoreCipher` 포함), `P/settings/SettingsRepository.kt`
- Test: `T/data/InMemoryJobStore.kt`(테스트용 fake, Task 10에서 재사용), `T/settings/SettingsRepositoryTest.kt`

**Interfaces:**
- Consumes: `Segment` (Task 1), `TranscriberId` (Task 6), `TranslatorId` (Task 8), `WhisperModel` (Task 7), `SubtitleMode` (Task 1)
- Produces:
  - `enum class Stage { QUEUED, COPYING, EXTRACTING, TRANSCRIBING, TRANSLATING, DONE, FAILED, CANCELLED }`
  - `enum class ErrorKind { AUTH, MISSING_KEY, QUOTA, NETWORK, NO_AUDIO, STORAGE, MODEL_MISSING, UNKNOWN }`
  - `data class Job(val id: Long, val displayName: String, val sourceUri: String, val videoPath: String?, val durationMs: Long, val stage: Stage, val progress: Float, val errorKind: ErrorKind?, val errorMessage: String?, val language: String?, val chunkCount: Int, val chunksDone: Int, val chunkLanguages: List<String>, val inputTokens: Long, val outputTokens: Long, val createdAt: Long)`
  - `interface JobStore { suspend fun create(displayName: String, sourceUri: String): Long; suspend fun get(id: Long): Job?; fun observe(id: Long): Flow<Job?>; fun observeAll(): Flow<List<Job>>; suspend fun update(id: Long, f: (Job) -> Job); suspend fun appendChunk(id: Long, pieces: List<Segment>, chunksDone: Int, chunkLanguage: String?); suspend fun segments(id: Long): List<Segment>; fun observeSegments(id: Long): Flow<List<Segment>>; suspend fun setKorean(id: Long, byIndex: Map<Int, String>); suspend fun replaceSegments(id: Long, segments: List<Segment>); suspend fun delete(id: Long) }`: `appendChunk`는 세그먼트 추가와 `chunksDone`/`chunkLanguages` 갱신을 하나의 트랜잭션으로 처리한다
  - `data class AppSettings(val transcriber: TranscriberId = TranscriberId.GEMINI, val translator: TranslatorId = TranslatorId.GEMINI, val geminiTranscribeModel: String = "gemini-flash-latest", val geminiTranslateModel: String = "gemini-flash-latest", val claudeModel: String = "claude-opus-5-5", val localModel: WhisperModel = WhisperModel.BASE, val sourceLanguage: String? = null, val defaultMode: SubtitleMode = SubtitleMode.KOREAN, val groqBaseUrl: String = "https://api.groq.com/openai/v1/", val groqModel: String = "whisper-large-v3-turbo")`
  - `enum class ApiKeyType { GEMINI, CLAUDE, GROQ }`
  - `interface SecretCipher { fun encrypt(plain: String): String; fun decrypt(enc: String): String }`, `class KeystoreCipher : SecretCipher`(AndroidKeyStore 별칭 `subtitle_api_keys`, `AES/GCM/NoPadding`, IV를 앞에 붙인 뒤 Base64)
  - `class SettingsRepository(store: DataStore<Preferences>, cipher: SecretCipher) { val settings: Flow<AppSettings>; suspend fun update(f: (AppSettings) -> AppSettings); suspend fun apiKey(t: ApiKeyType): String?; suspend fun setApiKey(t: ApiKeyType, value: String?) }`

- [ ] **Step 1: 실패하는 테스트 작성**

```kotlin
@Test fun defaults_areGeminiForBoth() = runTest {
    val s = repo.settings.first(); assertEquals(TranscriberId.GEMINI, s.transcriber); assertEquals(TranslatorId.GEMINI, s.translator); assertEquals("claude-opus-5-5", s.claudeModel)
}
@Test fun apiKey_roundTrip_storedEncrypted() = runTest {
    repo.setApiKey(ApiKeyType.GEMINI, "secret-123"); assertEquals("secret-123", repo.apiKey(ApiKeyType.GEMINI))
    assertFalse(prefsFile.readBytes().toString(Charsets.ISO_8859_1).contains("secret-123"))
}
@Test fun settings_update_persists() = runTest { repo.update { it.copy(translator = TranslatorId.CLAUDE) }; assertEquals(TranslatorId.CLAUDE, repo.settings.first().translator) }
```
(테스트용 cipher는 `ReverseBase64Cipher`이고, DataStore는 `PreferenceDataStoreFactory.create { tmp.newFile("s.preferences_pb") }`로 만든다)

- [ ] **Step 2~4: 실패 확인 → 구현(Room 엔티티: `JobEntity`, `SegmentEntity(jobId, idx, startMs, endMs, source, korean)` PK(jobId, idx), `chunkLanguages`는 쉼표로 이은 문자열) → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest --tests '*.settings.*' :app:compileDebugKotlin`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): Room 작업 저장소와 Keystore 암호화 설정"`

---

### Task 10: 파이프라인 실행기 + WorkManager 워커

**Files:**
- Create: `P/pipeline/PipelineEnv.kt`, `P/pipeline/PipelineRunner.kt`, `P/pipeline/AndroidPipelineEnv.kt`, `P/pipeline/SubtitleWorker.kt`, `P/pipeline/Notifications.kt`, `P/pipeline/JobScheduler.kt`
- Modify: `AndroidManifest.xml`(WorkManager `SystemForegroundService`에 `foregroundServiceType="dataSync"`)
- Test: `T/pipeline/PipelineRunnerTest.kt`

**Interfaces:**
- Consumes: `JobStore`, `Job`, `Stage`, `ErrorKind`, `AppSettings`, `SettingsRepository` (Task 9); `Transcriber`, `TimestampMerger`, `LanguageCodes` (Task 6); `Translator`, `TranslationBatcher` (Task 8); `Chunker`, `PcmSource` (Task 2); `AudioExtractor`, `NoAudioTrackException` (Task 4); `ApiError` (Task 3); `LocalModelMissingException` (Task 7)
- Produces:
  - `interface PipelineEnv { suspend fun ensureVideoCopied(job: Job, onProgress: (Float) -> Unit): String; suspend fun ensurePcm(job: Job, onProgress: (Float) -> Unit): PcmSource; fun deletePcm(job: Job); suspend fun settings(): AppSettings; suspend fun transcriber(s: AppSettings): Transcriber; suspend fun translator(s: AppSettings): Translator }`: transcriber/translator는 키가 없으면 `MissingKeyException(type)`을 던진다
  - `class MissingKeyException(val type: ApiKeyType) : Exception()`, `class InsufficientStorageException : Exception()`
  - `class PipelineRunner(store: JobStore, env: PipelineEnv) { suspend fun run(jobId: Long) }`
  - `object JobScheduler { fun enqueue(context: Context, jobId: Long); fun cancel(context: Context, jobId: Long) }`: unique work 이름은 `job-$id`, `ExistingWorkPolicy.KEEP`, 조건은 네트워크 연결이다(폰 내 + Gemini 번역도 번역 단계에서 네트워크가 필요하므로)
- `run` 흐름: `videoPath == null`이면 COPYING을 한다. 그다음 EXTRACTING(`ensurePcm`)을 하고 durationMs를 기록한다. TRANSCRIBING에서는 `Chunker.plan`으로 `chunkCount`를 기록하고 `chunksDone`부터 청크를 처리한다. 청크마다 `transcribeChunk` → `offset` → `appendChunk`를 하고, 세그먼트 index는 기존 개수에서 이어 간다. 언어는 `chunkLanguages`의 최빈값으로 정한다. 그 언어가 `"ko"`이면 TRANSLATING을 건너뛰고, 아니면 `TranslationBatcher`를 돌리며 `onBatch`에서 `setKorean`과 토큰 누적을 한다. 끝나면 DONE으로 바꾸고 `deletePcm`을 호출한다.
- 오류 매핑: `ApiError.Auth`→AUTH, `MissingKeyException`→MISSING_KEY, `ApiError.RateLimited`→QUOTA, `ApiError.Network`/`Server`→NETWORK, `NoAudioTrackException`→NO_AUDIO, `InsufficientStorageException`→STORAGE, `LocalModelMissingException`→MODEL_MISSING, 나머지는 UNKNOWN이다. 이때 stage는 FAILED가 되고 끝난 데이터는 보존한다. `CancellationException`은 CANCELLED로 바꾼 뒤 다시 던진다.
- `AndroidPipelineEnv.ensureVideoCopied`: `filesDir/videos/{id}.{ext}`로 복사한다. 복사 전에 `StatFs` 여유 공간이 원본 크기 + 200MB보다 작으면 `InsufficientStorageException`을 던진다. PCM은 `filesDir/pcm/{id}.pcm`에 둔다.
- `SubtitleWorker`: `CoroutineWorker`이고 `setForeground`(진행률 알림, 채널 `subtitle_jobs`, dataSync 타입)를 쓴다. `PipelineRunner.run`을 호출하고 진행률은 store에 기록한다.

- [ ] **Step 1: 실패하는 테스트 작성** (InMemoryJobStore + FakeEnv + `ArrayPcmSource` 3청크 분량 + Fake 엔진)

```kotlin
@Test fun happyPath_transcribesAllChunks_translates_done() = runTest {
    runner.run(id); val j = store.get(id)!!
    assertEquals(Stage.DONE, j.stage); assertEquals(j.chunkCount, j.chunksDone); assertTrue(store.segments(id).all { it.korean != null })
    assertTrue(env.pcmDeleted)
}
@Test fun failureMidway_keepsFinishedChunks_andResumes() = runTest {
    fakeTranscriber.failOnCall = 2 with ApiError.Network(IOException())
    runner.run(id); assertEquals(Stage.FAILED, store.get(id)!!.stage); assertEquals(ErrorKind.NETWORK, store.get(id)!!.errorKind); assertEquals(1, store.get(id)!!.chunksDone)
    fakeTranscriber.failOnCall = null; runner.run(id)
    assertEquals(Stage.DONE, store.get(id)!!.stage); assertEquals(listOf(1, 2, 3), fakeTranscriber.chunkCallOrder)  // 청크 0은 다시 부르지 않음
    assertEquals((0 until store.segments(id).size).toList(), store.segments(id).map { it.index })
}
@Test fun authError_setsAuthKind() = runTest { /* transcriber가 ApiError.Auth → FAILED, AUTH */ }
@Test fun missingKey_setsMissingKeyKind() = runTest { /* env.transcriber가 MissingKeyException → MISSING_KEY */ }
@Test fun koreanSource_skipsTranslation() = runTest { /* 모든 청크 language "ko" → translator 호출 0회, DONE */ }
@Test fun segmentsAreOffsetByChunkStart() = runTest { /* 2번째 청크의 piece(0..1000) → startMs == chunks[1].startMs */ }
@Test fun noAudio_setsNoAudioKind() = runTest { /* ensurePcm이 NoAudioTrackException → NO_AUDIO */ }
@Test fun insufficientStorage_setsStorageKind() = runTest { /* ensureVideoCopied가 InsufficientStorageException → STORAGE */ }
```

- [ ] **Step 2~4: 실패 확인 → 구현 → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest --tests '*.pipeline.*' :app:assembleDebug`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): 이어서 처리되는 자막 파이프라인과 백그라운드 워커"`

---

### Task 11: UI — 공유 수신, 홈, 진행, 설정

**Files:**
- Create: `P/share/ShareIntentParser.kt`, `P/App.kt`(Application: DB·SettingsRepository 싱글턴), `P/ui/AppNav.kt`, `P/ui/home/HomeScreen.kt`, `P/ui/home/HomeViewModel.kt`, `P/ui/job/ProgressScreen.kt`, `P/ui/job/JobViewModel.kt`, `P/ui/settings/SettingsScreen.kt`, `P/ui/settings/SettingsViewModel.kt`, `P/ui/ErrorText.kt`
- Modify: `P/MainActivity.kt`(onCreate/onNewIntent에서 공유 처리), `AndroidManifest.xml`(MainActivity `launchMode="singleTask"`, intent-filter `ACTION_SEND` + `video/*`, `android:name=".App"`)
- Test: `T/share/ShareIntentParserTest.kt`, `T/ui/ErrorTextTest.kt`

**Interfaces:**
- Consumes: `JobStore`, `Job`, `Stage`, `ErrorKind`, `SettingsRepository`, `AppSettings`, `ApiKeyType` (Task 9); `JobScheduler` (Task 10); `GeminiClient.listModels` (Task 5); `WhisperModelManager` (Task 7)
- Produces:
  - `sealed interface ShareResult { data class Video(val uri: String, val displayName: String); data class Rejected(val messageKo: String) }`
  - `object ShareIntentParser { fun parse(action: String?, mimeType: String?, streamUri: String?, displayName: String?): ShareResult? }`: SEND가 아니면 null이다. mime이 `video/`가 아니거나 uri가 없으면 `Rejected("동영상 파일만 자막을 만들 수 있어요.")`다. 이름이 없으면 `"동영상"`을 쓴다
  - `fun ErrorKind.messageKo(): String`: AUTH "API 키가 올바르지 않아요. 설정에서 키를 확인해 주세요.", MISSING_KEY "설정에서 {엔진} API 키를 입력해 주세요.", QUOTA "사용량 한도를 넘었어요. 잠시 후 다시 시도해 주세요.", NETWORK "인터넷 연결을 확인한 뒤 다시 시도해 주세요.", NO_AUDIO "이 동영상에는 소리가 없어요.", STORAGE "저장 공간이 부족해요.", MODEL_MISSING "설정에서 폰 내 받아쓰기 모델을 먼저 내려받아 주세요.", UNKNOWN "알 수 없는 오류가 났어요."
  - 내비게이션 경로: `home`, `job/{id}`(stage가 DONE이면 편집기(Task 12), 그 외에는 진행 화면), `settings`
- 화면 동작:
  - 홈: `＋ 동영상 선택`(`OpenDocument("video/*")`)과 작업 목록(이름, 단계, 진행률)이 있다. 길게 누르면 삭제한다(사본 파일 포함).
  - 진행: 단계 체크리스트, 진행률, 엔진 표시, 취소 버튼이 있다. FAILED일 때는 `messageKo()`와 함께 `다시 시도`(enqueue)와 `설정 열기` 버튼을 보여 준다.
  - 설정: API 키 3개(마스킹 입력), 받아쓰기·번역 엔진 선택, Gemini 모델 선택(받아쓰기/번역 각각, `목록 불러오기` → `listModels`, 직접 입력도 가능), Claude 모델 3개 중 선택, 폰 내 모델 다운로드/삭제(진행률 표시), 원본 언어(자동/코드 입력), 기본 자막 모드, 고급(Groq 서버 주소·모델명), 사본 정리.
  - 첫 실행에 Gemini 키가 없으면 홈 상단에 "설정에서 Gemini API 키를 입력하세요" 카드를 띄운다.
  - Android 13 이상에서는 알림 권한을 요청한다.

- [ ] **Step 1: 실패하는 테스트 작성**

```kotlin
@Test fun send_video_accepted() = assertEquals(ShareResult.Video("content://a/1", "m.mp4"), ShareIntentParser.parse(Intent.ACTION_SEND, "video/mp4", "content://a/1", "m.mp4"))
@Test fun send_image_rejected() = assertTrue(ShareIntentParser.parse(Intent.ACTION_SEND, "image/png", "content://a/1", null) is ShareResult.Rejected)
@Test fun send_noUri_rejected() = assertTrue(ShareIntentParser.parse(Intent.ACTION_SEND, "video/mp4", null, null) is ShareResult.Rejected)
@Test fun view_ignored() = assertNull(ShareIntentParser.parse(Intent.ACTION_VIEW, "video/mp4", "content://a/1", null))
@Test fun errorMessages_allKorean_nonEmpty() = ErrorKind.entries.forEach { assertTrue(it.messageKo().isNotBlank()) }
```
(`Intent.ACTION_SEND`는 문자열 상수 `"android.intent.action.SEND"`로 비교해서 JVM 테스트에서도 돌아가게 한다)

- [ ] **Step 2~4: 실패 확인 → 구현 → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): 공유 수신·홈·진행·설정 화면"`

---

### Task 12: 편집기·플레이어·내보내기(SRT, 하드섭)

**Files:**
- Create: `P/ui/editor/EditorScreen.kt`, `P/ui/editor/EditorViewModel.kt`, `P/ui/editor/SegmentEditDialog.kt`, `P/export/SrtExporter.kt`, `P/export/BurnInExporter.kt`, `P/export/SubtitleTextOverlay.kt`, `P/export/SrtFileName.kt`
- Test: `T/export/SrtFileNameTest.kt`

**Interfaces:**
- Consumes: `Segment`, `SubtitleMode`, `displayText`, `Srt`, `SegmentEdits`, `SubtitleLookup` (Task 1); `JobStore` (Task 9); `TokenUsage`, `Pricing` (Task 8)
- Produces:
  - `object SrtFileName { fun of(videoName: String, mode: SubtitleMode): String }`: 확장자를 떼고 KOREAN은 `.ko.srt`, DUAL은 `.dual.srt`, SOURCE는 `.orig.srt`를 붙인다. 파일명에 쓸 수 없는 문자 `\/:*?"<>|`는 `_`로 바꾼다
  - `class SrtExporter(context: Context) { suspend fun write(uri: Uri, segments: List<Segment>, mode: SubtitleMode) }`
  - `class SubtitleTextOverlay(segments: List<Segment>, mode: SubtitleMode) : TextOverlay()`: `getText(presentationTimeUs)`는 `SubtitleLookup.at`의 `displayText`를 SpannableString으로 돌려준다(흰 글자). 해당 자막이 없으면 빈 문자열이다. 위치는 하단 중앙이다
  - `class BurnInExporter(context: Context) { suspend fun export(video: File, segments: List<Segment>, mode: SubtitleMode, displayName: String, onProgress: (Float) -> Unit): Uri }`: Media3 `Transformer` + `Effects(emptyList(), listOf(OverlayEffect(listOf(overlay))))`로 cache에 출력하고, MediaStore `Movies/SubtitleApp/{name}.sub.mp4`로 복사한다. 진행률은 `getProgress`를 500ms마다 폴링해 얻는다
- 편집기 화면: 위쪽은 ExoPlayer(`PlayerView` AndroidView)와 자막 오버레이 Text다. 100ms마다 `currentPosition`으로 `SubtitleLookup.at`을 조회하고, 외곽선 효과를 위해 그림자를 넣는다. 그 아래에 모드 토글(한국어|이중|원문), 싱크 버튼(−0.5s, −0.1s, +0.1s, +0.5s → `shiftAll` + `replaceSegments`), 내보내기 메뉴(`SRT 저장` → `CreateDocument("application/x-subrip")`에 `SrtFileName.of`로 이름 제안, `자막 입힌 동영상 만들기` → 진행 다이얼로그)가 있다. 맨 아래 목록은 시간, 원문, 한국어를 보여 주고 번역이 null이면 "번역 없음" 표시를 단다. 줄을 탭하면 seek하고, 연필 아이콘은 `SegmentEditDialog`(원문/한국어/시작/끝 → `SegmentEdits.update`), 삭제는 `SegmentEdits.delete`로 처리한다. 상단에는 사용 토큰과(Claude일 때) 대략의 비용 `≈ $x.xx`를 표시한다.

- [ ] **Step 1: 실패하는 테스트 작성**

```kotlin
@Test fun names() {
    assertEquals("movie.ko.srt", SrtFileName.of("movie.mp4", SubtitleMode.KOREAN))
    assertEquals("a_b.dual.srt", SrtFileName.of("a:b.mkv", SubtitleMode.DUAL))
    assertEquals("clip.orig.srt", SrtFileName.of("clip", SubtitleMode.SOURCE))
}
```

- [ ] **Step 2~4: 실패 확인 → 구현 → 통과 확인** — Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug`

- [ ] **Step 5: Commit** — `git commit -m "feat(subtitle-app): 자막 편집기·플레이어·SRT/하드섭 내보내기"`

---

### Task 13: 릴리스 빌드, 문서, GitHub Release

**Files:**
- Modify: `subtitle-app/app/build.gradle.kts`(`signingConfigs.release`는 Gradle 속성 `subtitle.keystore`, `subtitle.keystore.password`, `subtitle.key.alias`, `subtitle.key.password`가 있을 때만 쓴다. release `isMinifyEnabled = false`. `versionCode = 1`, `versionName = "1.0.0"`)
- Create: `subtitle-app/RELEASE_NOTES.md`(v1.0.0 기능 요약, 설치 방법 한 줄, 서명키 안내)
- Create: `subtitle-app/README.md`(한국어: 설치 방법, "출처를 알 수 없는 앱" 허용, 키 발급처는 Gemini `aistudio.google.com/apikey` / Claude 콘솔 / Groq 콘솔, 사용법, 엔진별 필요한 키 표, 비용 안내, 알려진 제약)

- [ ] **Step 1: 서명키 생성(저장소 밖)** — `keytool -genkeypair -keystore ~/.subtitle-keys/release.jks -alias subtitle -keyalg RSA -keysize 4096 -validity 36500 -storepass <랜덤> -keypass <랜덤> -dname "CN=Subtitle App"`. 비밀번호는 `~/.gradle/gradle.properties`에 둔다(저장소 밖).

- [ ] **Step 2: 전체 테스트 + 릴리스 빌드** — Run: `./gradlew :app:testDebugUnitTest :app:assembleRelease && ~/android-sdk/build-tools/37.0.0/apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk`. Expected: 모든 테스트 PASS, `Verified using v2 scheme ... true`

- [ ] **Step 3: APK 내용 점검** — `unzip -l app-release.apk | grep -E "libsubtitle_whisper.so|classes.dex"`로 둘 다 있는지 확인한다. `strings`로 키 형태 문자열(`AIza`, `sk-ant`, `gsk_`)이 없는지 확인한다.

- [ ] **Step 4: Commit + push** — `git commit -m "chore(subtitle-app): 릴리스 서명 설정과 사용 설명서"` 후 `git push -u origin ccr-835181b3-xaz1aq`

- [ ] **Step 5: GitHub Release 생성 및 APK 업로드**

```bash
REL=$(gh api repos/hhjjlee/nation_export_csv_data/releases -f tag_name=subtitle-app-v1.0.0 -f target_commitish=ccr-835181b3-xaz1aq -f name="자막 번역기 v1.0.0" -F prerelease=true -f body="$(cat subtitle-app/RELEASE_NOTES.md)" --jq .id)
gh api --method POST -H "Content-Type: application/vnd.android.package-archive" "https://uploads.github.com/repos/hhjjlee/nation_export_csv_data/releases/$REL/assets?name=subtitle-app-v1.0.0.apk" --input subtitle-app/app/build/outputs/apk/release/app-release.apk --jq .browser_download_url
```
Expected: `https://github.com/hhjjlee/nation_export_csv_data/releases/download/subtitle-app-v1.0.0/subtitle-app-v1.0.0.apk`
