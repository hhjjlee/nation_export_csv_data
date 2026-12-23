package com.subtitlemaker.app.data

/** 한 작업의 자막 줄 수와, 그중 한국어 번역이 비어 있는 줄 수. */
data class SegmentCount(val lines: Int, val untranslated: Int)
