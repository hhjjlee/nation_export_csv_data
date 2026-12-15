package com.photorenamer.app.testing

import com.photorenamer.app.ai.EncodedImage
import com.photorenamer.app.ai.NamingResult
import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.ai.Suggestion
import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.learn.RuleLearner
import com.photorenamer.app.learn.TitleCorrection
import com.photorenamer.app.learn.TitleRuleStore
import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.media.ImageUnreadable
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.app.share.SharedPhotoResolver
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

/** 서울 시각 정오의 epoch ms. */
fun seoulNoonMs(year: Int, month: Int, day: Int): Long =
    LocalDateTime.of(year, month, day, 12, 0).atZone(SEOUL).toInstant().toEpochMilli()

fun photo(uri: String, name: String, folder: String = "external_primary:Pictures/", takenMs: Long? = seoulNoonMs(2026, 12, 10)) =
    Photo(uri = uri, name = name, folderKey = folder, albumName = "Pictures", takenMs = takenMs, modifiedSec = 0, addedSec = 0)

fun result(title: String, date: String? = null, usage: TokenUsage = TokenUsage(100, 10)) = NamingResult(Suggestion(title, date), usage)

/** 메모리 안의 갤러리. 같은 폴더에 같은 이름(대소문자 무시)을 만들려 하면 실패해서, 덮어쓰기를 테스트가 잡아낸다. */
class FakeMediaGateway(initial: List<Photo>) : MediaGateway {
    val photos = LinkedHashMap<String, Photo>().apply { initial.forEach { put(it.uri, it) } }
    var failRename: Set<String> = emptySet()

    /** 시스템이 요청한 이름을 조금 바꿔 붙이는 경우를 흉내 낸다. */
    var renameTransform: (String) -> String = { it }
    val renameCalls = mutableListOf<Pair<String, String>>()

    /** 갤러리를 읽지 못하는 경우(권한 없음 등)를 흉내 낸다. */
    var failList: Exception? = null

    override suspend fun listPhotos(): List<Photo> {
        failList?.let { throw it }
        return photos.values.toList()
    }

    /** 이 사진들은 조회 자체가 실패한다(권한이 사라짐 등). */
    var failFind: Set<String> = emptySet()

    override suspend fun find(uri: String): Photo? {
        if (uri in failFind) throw SecurityException("조회 거부")
        return photos[uri]
    }

    override suspend fun findById(id: Long): Photo? = photos.values.firstOrNull { it.uri.substringAfterLast('/') == id.toString() }

    override suspend fun namesInFolder(folderKey: String): Set<String> =
        photos.values.filter { it.folderKey == folderKey }.map { it.name.lowercase() }.toSet()

    override suspend fun rename(uri: String, newName: String): String {
        renameCalls += uri to newName
        if (uri in failRename) throw IllegalStateException("시스템이 거부함")
        val p = photos[uri] ?: throw IllegalStateException("없는 파일")
        val actual = renameTransform(newName)
        check(photos.values.none { it.uri != uri && it.folderKey == p.folderKey && it.name.equals(actual, ignoreCase = true) }) {
            "다른 파일을 덮어쓰려 함: $actual"
        }
        photos[uri] = p.copy(name = actual)
        return actual
    }

    override suspend fun findByName(name: String, size: Long?): List<Photo> = photos.values.filter { it.name == name }

    /** 이 주소의 사진은 사본 저장이 실패한다. */
    var failCopy: Set<String> = emptySet()
    val copyCalls = mutableListOf<Pair<String, String>>()
    private var nextCopyId = 9_001L

    override suspend fun saveCopy(sourceUri: String, name: String): Photo {
        copyCalls += sourceUri to name
        if (sourceUri in failCopy) throw IllegalStateException("시스템이 거부함")
        val actual = renameTransform(name)
        check(photos.values.none { it.folderKey == CopyFolder.KEY && it.name.equals(actual, ignoreCase = true) }) {
            "다른 파일을 덮어쓰려 함: $actual"
        }
        val saved = Photo(
            "content://media/external_primary/images/media/${nextCopyId++}", actual, CopyFolder.KEY, CopyFolder.ALBUM,
            takenMs = null, modifiedSec = 0, addedSec = 0,
        )
        photos[saved.uri] = saved
        return saved
    }
}

class FakeHistoryStore : HistoryStore {
    val records = mutableListOf<RenameRecord>()
    private val flow = MutableStateFlow<List<RenameRecord>>(emptyList())
    private var nextId = 1L

    override fun observeAll(): Flow<List<RenameRecord>> = flow

    override suspend fun add(record: RenameRecord): Long {
        val id = nextId++
        records += record.copy(id = id)
        publish()
        return id
    }

    override suspend fun setState(id: Long, state: RecordState) {
        val i = records.indexOfFirst { it.id == id }
        if (i >= 0) records[i] = records[i].copy(state = state)
        publish()
    }

    override suspend fun clear() {
        records.clear()
        publish()
    }

    private fun publish() {
        flow.value = records.sortedByDescending { it.id }
    }
}

/** 테스트용 암호화: 뒤집은 뒤 Base64. 평문이 파일에 그대로 남지 않는지만 확인하면 된다. */
class ReverseBase64Cipher : SecretCipher {
    override fun encrypt(plain: String): String = Base64.getEncoder().encodeToString(plain.reversed().toByteArray())
    override fun decrypt(enc: String): String = String(Base64.getDecoder().decode(enc)).reversed()
}

/** 이미지 대신 주소를 그대로 담아 돌려줘서, 가짜 엔진이 어떤 사진인지 알 수 있게 한다. */
class FakeImageSource(var unreadable: Set<String> = emptySet()) : ImageSource {
    override suspend fun load(uri: String): EncodedImage =
        if (uri in unreadable) throw ImageUnreadable() else EncodedImage(base64 = uri)
}

/** [answer]는 사진 주소를 받아 결과를 돌려주거나 예외를 던진다. 동시에 몇 개가 돌았는지도 센다. */
class FakeNamer(private val answer: suspend (uri: String) -> NamingResult) : PhotoNamer {
    val calls = mutableListOf<String>()
    val instructions = mutableListOf<String>()

    /** 요청마다 함께 받은 이름 규칙. */
    val titleRules = mutableListOf<List<String>>()
    var maxActive = 0
        private set
    private var active = 0

    override suspend fun suggest(image: EncodedImage, extraInstruction: String, titleRules: List<String>): NamingResult {
        calls += image.base64
        instructions += extraInstruction
        this.titleRules += titleRules
        active++
        maxActive = maxOf(maxActive, active)
        try {
            return answer(image.base64)
        } finally {
            active--
        }
    }
}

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

/** 고친 제목을 받아 정해 둔 규칙을 답한다. 무엇을 받았는지 적어 둔다. */
class FakeRuleLearner(
    var answer: suspend (corrections: List<TitleCorrection>, existing: List<String>) -> List<String> = { _, _ -> emptyList() },
) : RuleLearner {
    /** 요청마다 (고친 제목들, 그때 저장되어 있던 규칙). */
    val calls = mutableListOf<Pair<List<TitleCorrection>, List<String>>>()

    override suspend fun learn(corrections: List<TitleCorrection>, existingRules: List<String>): List<String> {
        calls += corrections to existingRules
        return answer(corrections, existingRules)
    }
}

/** 메모리 안의 이름 규칙 저장소. */
class FakeRuleStore(initial: List<String> = emptyList()) : TitleRuleStore {
    var saved: List<String> = initial
    var failOnAdd: Exception? = null

    /** 저장하기 직전에 부른다. 저장이 오래 걸리는 상황을 만들 때 쓴다. */
    var beforeAdd: suspend () -> Unit = {}

    override suspend fun titleRules(): List<String> = saved

    override suspend fun addTitleRules(rules: List<String>): Int {
        beforeAdd()
        failOnAdd?.let { throw it }
        val next = TitleRules.add(saved, rules)
        return (next.size - saved.size).also { saved = next }
    }
}
