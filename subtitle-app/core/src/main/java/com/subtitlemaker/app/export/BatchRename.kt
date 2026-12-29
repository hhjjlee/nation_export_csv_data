package com.subtitlemaker.app.export

/**
 * 이름 한꺼번에 바꾸기 규칙. 적용 순서: [newBase](있으면 "새이름_01"처럼 번호) → [find]를 [replace]로 → 앞에 [prefix], 뒤에 [suffix].
 * 확장자(.mp4 등)는 건드리지 않는다.
 */
data class RenameRule(
    val prefix: String = "",
    val suffix: String = "",
    val find: String = "",
    val replace: String = "",
    val newBase: String = "",
    val start: Int = 1,
) {
    val isEmpty: Boolean get() = prefix.isEmpty() && suffix.isEmpty() && find.isEmpty() && newBase.isBlank()
}

object BatchRename {
    private val forbidden = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    /** [names]의 순서대로 새 이름. 바꾼 결과가 비면 원래 이름, 같은 이름이 겹치면 " (2)"처럼 번호를 붙인다. */
    fun apply(names: List<String>, rule: RenameRule, taken: Set<String> = emptySet()): List<String> {
        val width = maxOf(2, (rule.start + names.size - 1).toString().length)
        // [taken]: 바꾸지 않는 다른 파일들의 이름(같은 폴더). 그 이름과도 겹치지 않게 한다.
        val used = taken.map { it.lowercase() }.toMutableSet()
        return names.mapIndexed { i, name ->
            val dot = name.lastIndexOf('.')
            val hasExt = dot > 0 && dot >= name.length - 6
            val base = if (hasExt) name.substring(0, dot) else name
            val ext = if (hasExt) name.substring(dot) else ""
            var b = if (rule.newBase.isNotBlank()) "${rule.newBase.trim()}_${(rule.start + i).toString().padStart(width, '0')}" else base
            if (rule.find.isNotEmpty()) b = b.replace(rule.find, rule.replace)
            b = (rule.prefix + b + rule.suffix).replace(forbidden, "_").trim()
            if (b.isEmpty()) b = base
            var candidate = b + ext
            var n = 2
            while (!used.add(candidate.lowercase())) candidate = "$b (${n++})$ext"
            candidate
        }
    }
}
