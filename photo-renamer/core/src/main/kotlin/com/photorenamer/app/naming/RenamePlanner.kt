package com.photorenamer.app.naming

import java.util.Locale

/** 같은 이름이 있으면 확장자 앞에 " (2)", " (3)"…을 붙인다. 대소문자는 구분하지 않는다. */
object Deduper {
    /** [taken]은 이미 쓰이는 이름들(소문자). */
    fun unique(base: String, ext: String, taken: Set<String>): String = unique(base, ext) { it in taken }

    fun unique(base: String, ext: String, isTaken: (lowercaseName: String) -> Boolean): String {
        var candidate = base + ext
        var n = 2
        while (isTaken(candidate.lowercase(Locale.ROOT))) {
            candidate = "$base ($n)$ext"
            n++
        }
        return candidate
    }
}

/**
 * 이름을 바꿔 달라는 요청 한 건. [desiredBase]는 확장자를 뺀 새 이름(사용자가 고쳤을 수 있다).
 * [copy]가 true면 이름을 바꾸는 것이 아니라 [folderKey] 폴더에 새 파일(사본)로 저장하는 요청이다.
 */
data class RenameRequest(
    val uri: String,
    val currentName: String,
    val folderKey: String,
    val desiredBase: String,
    val copy: Boolean = false,
)

object RenamePlanner {
    /**
     * 요청들의 최종 이름을 정한다(uri → 확장자를 포함한 새 이름).
     * 쓸 수 없는 이름이거나 지금 이름과 같으면(사본은 제외) 결과에서 뺀다. 폰의 저장소는 대소문자를 구분하지 않아서,
     * 대소문자만 다른 이름도 같은 이름으로 친다(바꾸려 하면 시스템이 "이미 있는 이름"으로 보고 번호를 붙여 버린다).
     * [folderNames]는 폴더별로 지금 있는 이름들(소문자). 같은 묶음 안에서 겹치는 이름에도 번호를 붙인다.
     */
    fun plan(requests: List<RenameRequest>, folderNames: Map<String, Set<String>>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val assigned = HashMap<String, MutableSet<String>>()
        for (r in requests) {
            val ext = FileNames.split(r.currentName).second
            val base = FileNames.fit(FileNames.cleanBase(r.desiredBase), ext)
            // 사본은 새로 생기는 파일이다. 이름이 그대로여도 저장하고, 폴더에 있는 어떤 이름과도 겹치면 안 된다.
            if (base.isEmpty() || (!r.copy && (base + ext).equals(r.currentName, ignoreCase = true))) continue
            val existing = folderNames[r.folderKey].orEmpty()
            val own = if (r.copy) null else r.currentName.lowercase(Locale.ROOT)
            val mine = assigned.getOrPut(r.folderKey) { HashSet() }
            val finalName = Deduper.unique(base, ext) { (it != own && it in existing) || it in mine }
            mine += finalName.lowercase(Locale.ROOT)
            out[r.uri] = finalName
        }
        return out
    }
}
