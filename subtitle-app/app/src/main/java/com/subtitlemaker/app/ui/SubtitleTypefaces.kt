package com.subtitlemaker.app.ui

import android.content.Context
import android.graphics.Typeface
import com.subtitlemaker.app.model.SubtitleFont
import com.subtitlemaker.app.model.SubtitleStyle
import java.io.File

/** 자막 글꼴 → 안드로이드 [Typeface]. 불러온 글꼴이 없거나 깨졌으면 기본 글꼴. */
object SubtitleTypefaces {
    fun customFile(context: Context): File = File(File(context.filesDir, "fonts"), "custom-font")

    fun of(context: Context, style: SubtitleStyle): Typeface = when (style.font) {
        SubtitleFont.DEFAULT -> Typeface.DEFAULT
        SubtitleFont.BOLD_SANS -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        SubtitleFont.SERIF -> Typeface.SERIF
        SubtitleFont.HANDWRITING -> Typeface.create("cursive", Typeface.NORMAL)
        SubtitleFont.MONO -> Typeface.MONOSPACE
        SubtitleFont.CUSTOM -> loadCustom(customFile(context)) ?: Typeface.DEFAULT
    }

    /** 글꼴 파일을 읽어 본다. 글꼴이 아니면 null. */
    fun loadCustom(file: File): Typeface? =
        if (!file.isFile || file.length() == 0L) null
        // Typeface.Builder는 글꼴이 아닌 파일이면 null을 준다(createFromFile은 조용히 기본 글꼴을 줄 수 있다).
        else runCatching { Typeface.Builder(file).build() }.getOrNull()
}
