package com.photorenamer.app.rename

import com.photorenamer.app.media.CopyFolder

/** 미리보기 화면의 문구. 이름을 바꾸는 사진과 사본으로 저장하는 사진이 한 묶음에 섞일 수 있다. */
object PreviewText {
    /** 확인 버튼. [renames]는 이름을 바꿀 사진 수, [copies]는 사본으로 저장할 사진 수. */
    fun confirm(renames: Int, copies: Int): String = when {
        renames + copies == 0 -> "바꿀 사진이 없어요"
        copies == 0 -> "${renames}장 이름 바꾸기"
        renames == 0 -> "${copies}장 저장"
        else -> "${renames + copies}장 이름 바꾸기·저장"
    }

    /** 실제로 일하는 동안 보여 주는 글. */
    fun working(renames: Int, copies: Int): String = when {
        copies == 0 -> "이름을 바꾸는 중…"
        renames == 0 -> "사본을 저장하는 중…"
        else -> "이름을 바꾸고 사본을 저장하는 중…"
    }

    /**
     * 갤러리에 원본이 없어 사본으로 저장될 사진이 [copies]장 있을 때의 안내. 없으면 null.
     * 사진을 모두 볼 수 없는 상태([fullAccess]가 false)면, 원본을 못 찾은 까닭이 그것일 수 있으므로 방법도 알려 준다.
     */
    fun copyNotice(copies: Int, fullAccess: Boolean): String? {
        if (copies <= 0) return null
        val where = "갤러리에 원본이 없는 ${copies}장은 '${CopyFolder.PATH.trimEnd('/')}'에 새 이름으로 저장돼요."
        return if (fullAccess) where else "$where 모든 사진 접근을 허용하면 갤러리 사진은 사본 없이 이름만 바꿀 수 있어요."
    }
}
