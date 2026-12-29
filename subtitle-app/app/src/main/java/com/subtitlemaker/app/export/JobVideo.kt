package com.subtitlemaker.app.export

import android.net.Uri
import com.subtitlemaker.app.convert.PlayableCopies
import com.subtitlemaker.app.data.Job
import java.io.File

/**
 * 작업의 동영상: 재생용으로 바꾼 MP4(WMV 등 앱이 바로 못 여는 형식) → 앱이 만든 사본 → 원본 Uri.
 */
fun Job.videoUri(): Uri = PlayableCopies.existing(id)?.let(Uri::fromFile)
    ?: videoPath?.let(::File)?.takeIf { it.isFile }?.let(Uri::fromFile) ?: Uri.parse(sourceUri)

/** 작업에서 쓸 동영상과, 그 동영상에 자막이 이미 그려져 있는지. */
data class JobSource(val uri: Uri, val subtitlesBaked: Boolean)

/**
 * 보고·캡처하고·편집할 동영상: 사본 → 원본. 원본을 지웠고 사본도 없으면 갤러리의 자막 입힌 동영상을 쓴다
 * (그 영상에는 자막이 이미 들어 있으므로 자막을 또 그리지 않는다).
 */
fun Job.source(output: JobOutput?): JobSource {
    val copyExists = videoPath?.let { File(it).isFile } == true || com.subtitlemaker.app.convert.PlayableCopies.existing(id) != null
    val burned = output?.burnedUri
    return if (!copyExists && output?.originalDeletedAt != null && burned != null) JobSource(Uri.parse(burned), true)
    else JobSource(videoUri(), false)
}
