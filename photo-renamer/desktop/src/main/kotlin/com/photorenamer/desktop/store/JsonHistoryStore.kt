package com.photorenamer.desktop.store

import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 이름을 바꾼 기록을 파일 하나에 한 줄씩 덧붙여 적는다(줄마다 JSON 하나).
 * 덧붙이기만 하므로 사진을 한 장 바꿀 때마다 곧바로 남길 수 있고, 쓰다가 꺼져도 그 앞의 줄은 그대로다.
 * 읽지 못하는 줄이 있으면 원래 파일을 `이름.bad`로 남겨 두고, 읽은 줄만으로 계속한다.
 */
class JsonHistoryStore(private val file: Path, private val io: CoroutineDispatcher = Dispatchers.IO) : HistoryStore {
    private val lock = Mutex()
    private val records = LinkedHashMap<Long, RenameRecord>()
    private var nextId = 1L
    private val flow = MutableStateFlow<List<RenameRecord>>(emptyList())

    /**
     * 기록을 파일에 남기지 못했을 때 알려 줄 말. 남기지 못해도 이름 바꾸기는 멈추지 않고,
     * 이번에 켠 동안에는 되돌릴 수 있다(프로그램을 끄면 그 기록은 사라진다).
     */
    val problem = MutableStateFlow<String?>(null)

    init {
        load()
    }

    override fun observeAll(): Flow<List<RenameRecord>> = flow

    override suspend fun add(record: RenameRecord): Long = change {
        val saved = record.copy(id = nextId)
        append(buildJsonObject { put("add", toJson(saved)) })
        nextId++
        records[saved.id] = saved
        saved.id
    }

    override suspend fun setState(id: Long, state: RecordState) = change {
        val old = records[id] ?: return@change
        append(buildJsonObject { putJsonObject("set") { put("id", id); put("state", state.name) } })
        records[id] = old.copy(state = state)
    }

    /** 다시 쓸 수 있게 됐으면 알림을 거둔다. */
    private fun wrote() {
        problem.value = null
    }

    override suspend fun clear() = change {
        // 번호는 이어 간다. 지운 뒤의 기록이 옛 번호와 섞이지 않는다.
        try {
            JsonFiles.write(file, nextLine() + "\n")
            wrote()
        } catch (e: IOException) {
            problem.value = CANNOT_WRITE
        }
        records.clear()
    }

    private suspend fun <T> change(block: () -> T): T = lock.withLock {
        withContext(io) { block().also { publish() } }
    }

    private fun publish() {
        flow.value = records.values.sortedByDescending { it.id }
    }

    private fun nextLine(): String = buildJsonObject { put("next", nextId) }.toString()

    /**
     * 한 줄 덧붙인다. 쓰지 못해도 예외를 던지지 않는다: 파일은 이미 이름이 바뀐 뒤라서, 여기서 멈추면
     * 바뀐 사진이 기록에 없는 채로 남고 결과 화면도 "바꾼 사진이 없다"고 말하게 된다.
     * 대신 기억에만 남겨 이번에 켠 동안은 되돌릴 수 있게 하고, [problem]으로 알린다.
     */
    private fun append(line: JsonObject) {
        try {
            file.parent?.let { Files.createDirectories(it) }
            Files.write(file, (line.toString() + "\n").toByteArray(Charsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)
            wrote()
        } catch (e: IOException) {
            problem.value = CANNOT_WRITE
        }
    }

    private fun load() {
        val text = try {
            String(Files.readAllBytes(file), Charsets.UTF_8)
        } catch (e: IOException) {
            return
        }
        var lines = 0
        var unreadable = 0
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            lines++
            try {
                apply(Json.parseToJsonElement(line).jsonObject)
            } catch (e: Exception) {
                unreadable++
            }
        }
        publish()
        try {
            if (unreadable > 0) Files.copy(file, JsonFiles.badCopyOf(file), StandardCopyOption.REPLACE_EXISTING)
            // 읽지 못한 줄을 걷어 내거나, 상태 변경이 많이 쌓였으면 지금 상태만 남겨 다시 쓴다.
            if (unreadable > 0 || lines > maxOf(records.size * 2, records.size + SLACK)) rewrite()
        } catch (e: IOException) {
            // 정리하지 못해도 읽은 기록으로 계속한다.
        }
    }

    private fun apply(line: JsonObject) {
        line["add"]?.let { added ->
            val r = fromJson(added.jsonObject)
            records[r.id] = r
            nextId = maxOf(nextId, r.id + 1)
        }
        line["set"]?.jsonObject?.let { set ->
            val id = set.getValue("id").jsonPrimitive.long
            val state = RecordState.valueOf(set.getValue("state").jsonPrimitive.content)
            records[id]?.let { records[id] = it.copy(state = state) }
        }
        line["next"]?.let { nextId = maxOf(nextId, it.jsonPrimitive.long) }
        require(line.keys.any { it == "add" || it == "set" || it == "next" }) { "알 수 없는 줄" }
    }

    private fun rewrite() {
        val all = buildString {
            append(nextLine()).append('\n')
            for (r in records.values) append(buildJsonObject { put("add", toJson(r)) }.toString()).append('\n')
        }
        JsonFiles.write(file, all)
    }

    private fun toJson(r: RenameRecord): JsonObject = buildJsonObject {
        put("id", r.id)
        put("batchId", r.batchId)
        put("uri", r.uri)
        put("oldName", r.oldName)
        put("newName", r.newName)
        put("renamedAt", r.renamedAt)
        put("state", r.state.name)
    }

    private fun fromJson(o: JsonObject): RenameRecord = RenameRecord(
        id = o.getValue("id").jsonPrimitive.long.also { require(it > 0) },
        batchId = o.getValue("batchId").jsonPrimitive.long,
        uri = o.getValue("uri").jsonPrimitive.content,
        oldName = o.getValue("oldName").jsonPrimitive.content,
        newName = o.getValue("newName").jsonPrimitive.content,
        renamedAt = o.getValue("renamedAt").jsonPrimitive.long,
        state = RecordState.valueOf(o.getValue("state").jsonPrimitive.content),
    )

    private companion object {
        const val CANNOT_WRITE = "기록을 파일에 남기지 못했어요(디스크가 찼거나 저장 폴더에 닿을 수 없는 듯해요). " +
            "바꾼 이름은 그대로이고 지금은 되돌릴 수 있지만, 프로그램을 끄면 그 기록은 사라져요."
        const val SLACK = 16
    }
}
