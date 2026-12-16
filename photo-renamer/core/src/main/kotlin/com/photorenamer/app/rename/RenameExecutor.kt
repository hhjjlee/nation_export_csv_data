package com.photorenamer.app.rename

import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.naming.Deduper
import com.photorenamer.app.naming.FileNames
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** 사진 한 장을 처리한 결과. */
sealed interface RenameOutcome {
    val uri: String

    data class Renamed(override val uri: String, val oldName: String, val newName: String) : RenameOutcome

    /** 새 이름의 사본을 저장했다. [uri]는 넘겨받은 주소, [savedUri]는 갤러리에 생긴 사본의 주소. */
    data class Copied(override val uri: String, val oldName: String, val newName: String, val savedUri: String) : RenameOutcome

    /** 일부러 건드리지 않았다. [name]은 그때의 파일 이름. */
    data class Skipped(override val uri: String, val name: String, val reason: String) : RenameOutcome

    data class Failed(override val uri: String, val name: String, val reason: String) : RenameOutcome
}

/**
 * 이름을 실제로 바꾸고(원본이 없는 사진은 사본으로 저장하고) 되돌린다. 이름 바꾸기는 시스템의 "수정 허용"을 받은 뒤에 부른다.
 * 한 장이 실패해도 나머지는 계속하고, 성공한 것은 곧바로 기록에 남긴다.
 */
class RenameExecutor(
    private val media: MediaGateway,
    private val history: HistoryStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun rename(plans: List<PlannedRename>): List<RenameOutcome> {
        val batchId = now()
        val folders = FolderNames()
        return plans.map { plan ->
            val result = if (plan.copy) copy(plan, folders) else change(plan.uri, expectedName = plan.oldName, desiredName = plan.newName, folders)
            // 이름은 이미 바뀌었다. 여기서 작업이 멈추면 되돌릴 길이 없어지므로, 기록만큼은 끝까지 남긴다.
            withContext(NonCancellable) {
                when (result) {
                    is RenameOutcome.Renamed -> history.add(
                        RenameRecord(batchId = batchId, uri = plan.uri, oldName = result.oldName, newName = result.newName, renamedAt = now()),
                    )
                    is RenameOutcome.Copied -> history.add(
                        RenameRecord(
                            batchId = batchId, uri = result.savedUri, oldName = result.oldName, newName = result.newName,
                            renamedAt = now(), state = RecordState.COPIED,
                        ),
                    )
                    else -> {}
                }
            }
            result
        }
    }

    /** 갤러리에 원본이 없는 사진을 새 이름의 사본으로 저장한다. 같은 이름이 있으면 덮어쓰지 않고 번호를 붙인다. */
    private suspend fun copy(plan: PlannedRename, folders: FolderNames): RenameOutcome = try {
        val names = folders.of(CopyFolder.KEY)
        val (base, ext) = FileNames.split(plan.newName)
        val saved = media.saveCopy(plan.uri, Deduper.unique(base, ext) { it in names })
        names += saved.name.lowercase(Locale.ROOT)
        RenameOutcome.Copied(plan.uri, plan.oldName, saved.name, saved.uri)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        RenameOutcome.Failed(plan.uri, plan.oldName, e.messageKo())
    }

    /** 새 이름 상태인 기록만 원래 이름으로 되돌린다. 나중에 바꾼 것부터 되돌려야 서로의 옛 이름을 막지 않는다. */
    suspend fun undo(records: List<RenameRecord>): List<RenameOutcome> {
        val folders = FolderNames()
        return records.filter { it.state == RecordState.RENAMED }.sortedByDescending { it.id }.map { record ->
            val result = change(record.uri, expectedName = record.newName, desiredName = record.oldName, folders)
            // 파일은 이미 원래 이름으로 돌아갔다. 기록의 상태만 남지 않으면 또 되돌리려 들게 되므로 끝까지 남긴다.
            withContext(NonCancellable) {
                when {
                    result is RenameOutcome.Renamed -> history.setState(record.id, RecordState.REVERTED)
                    result is RenameOutcome.Failed && result.reason == MISSING -> history.setState(record.id, RecordState.MISSING)
                }
            }
            result
        }
    }

    private suspend fun change(uri: String, expectedName: String, desiredName: String, folders: FolderNames): RenameOutcome {
        var shownName = expectedName
        return try {
            val current = media.find(uri) ?: return RenameOutcome.Failed(uri, expectedName, MISSING)
            shownName = current.name
            // 미리보기를 본 뒤 다른 앱이 이름을 바꿨다면, 사용자가 확인한 것과 다른 파일 상태이므로 건드리지 않는다.
            if (current.name != expectedName) return RenameOutcome.Skipped(uri, current.name, "그 사이 다른 곳에서 이름이 바뀌어 그대로 뒀어요.")
            if (current.name == desiredName) return RenameOutcome.Skipped(uri, current.name, "이미 같은 이름이에요.")
            val names = folders.of(current.folderKey)
            val own = current.name.lowercase(Locale.ROOT)
            val (base, ext) = FileNames.split(desiredName)
            val target = Deduper.unique(base, ext) { it != own && it in names }
            val actual = media.rename(uri, target)
            names -= own
            names += actual.lowercase(Locale.ROOT)
            RenameOutcome.Renamed(uri, current.name, actual)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 조회든 변경이든 한 장의 실패가 나머지를 멈추지 않게 한다.
            RenameOutcome.Failed(uri, shownName, e.messageKo())
        }
    }

    /** 폴더별로 지금 쓰이는 이름들. 한 묶음 안에서 바꾼 결과를 계속 반영한다. */
    private inner class FolderNames {
        private val cache = HashMap<String, MutableSet<String>>()

        suspend fun of(folderKey: String): MutableSet<String> =
            cache[folderKey] ?: media.namesInFolder(folderKey).toMutableSet().also { cache[folderKey] = it }
    }

    companion object {
        const val MISSING = "파일을 찾을 수 없어요."
    }
}
