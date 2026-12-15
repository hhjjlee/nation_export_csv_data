package com.photorenamer.app.rename

import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.media.CopyFolder

/** 이름 바꾸기·되돌리기 결과를 사용자에게 보여 줄 문장으로 만든다. */
object OutcomeText {
    fun renameTitle(outcomes: List<RenameOutcome>): String {
        val renamed = outcomes.count { it is RenameOutcome.Renamed }
        val copied = outcomes.count { it is RenameOutcome.Copied }
        return when {
            renamed > 0 && copied > 0 -> "${renamed}장 이름 바꿈, ${copied}장 사본 저장"
            copied > 0 -> "${copied}장을 사본으로 저장했어요."
            renamed > 0 -> "${renamed}장의 이름을 바꿨어요."
            else -> "이름을 바꾼 사진이 없어요."
        }
    }

    /** 결과 창에 덧붙이는 한 줄: 바꾼 이름은 되돌릴 수 있다는 것과 사본이 어디에 있는지. 한 일이 없으면 빈 글. */
    fun renameNote(outcomes: List<RenameOutcome>): String {
        val renamed = outcomes.any { it is RenameOutcome.Renamed }
        val copied = outcomes.any { it is RenameOutcome.Copied }
        val where = "사본은 갤러리의 '${CopyFolder.ALBUM}' 앨범에 있어요."
        return when {
            renamed && copied -> "이름을 바꾼 사진은 기록 화면에서 되돌릴 수 있어요. $where"
            copied -> "$where 넘겨받은 원래 사진은 그대로예요."
            renamed -> "기록 화면에서 언제든 원래 이름으로 되돌릴 수 있어요."
            else -> ""
        }
    }

    /** 바꾸지 않았거나 실패한 사진과 그 사유. */
    fun problems(outcomes: List<RenameOutcome>): List<String> = outcomes.mapNotNull {
        when (it) {
            is RenameOutcome.Renamed, is RenameOutcome.Copied -> null
            is RenameOutcome.Skipped -> "${it.name} — ${it.reason}"
            is RenameOutcome.Failed -> "${it.name} — ${it.reason}"
        }
    }

    /** [records]는 되돌리려 한 기록들. 원래 이름 그대로 돌아갔는지 가리는 데 쓴다. */
    fun undo(outcomes: List<RenameOutcome>, records: List<RenameRecord>): String {
        val restored = outcomes.filterIsInstance<RenameOutcome.Renamed>()
        val numbered = restored.count { o -> records.none { it.uri == o.uri && it.newName == o.oldName && it.oldName == o.newName } }
        val failed = outcomes.filterIsInstance<RenameOutcome.Failed>()
        val missing = failed.count { it.reason == RenameExecutor.MISSING }
        val other = failed.filter { it.reason != RenameExecutor.MISSING }
        val skipped = outcomes.count { it is RenameOutcome.Skipped }
        val parts = buildList {
            if (restored.isNotEmpty()) add("${restored.size}장을 원래 이름으로 되돌렸어요.")
            if (numbered > 0) add("그중 ${numbered}장은 원래 이름을 다른 파일이 쓰고 있어 번호를 붙였어요.")
            if (missing > 0) add("${missing}장은 파일을 찾을 수 없어요.")
            if (skipped > 0) add("${skipped}장은 그 뒤에 이름이 또 바뀌어서 그대로 뒀어요.")
            if (other.isNotEmpty()) add("${other.size}장은 되돌리지 못했어요(${other.first().reason}).")
        }
        return if (parts.isEmpty()) "되돌릴 것이 없어요." else parts.joinToString(" ")
    }
}
