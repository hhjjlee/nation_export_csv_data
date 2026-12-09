package com.subtitlemaker.app.export

import android.net.Uri
import com.subtitlemaker.app.data.Job
import java.io.File

/** 작업의 동영상: 앱이 만든 사본이 있으면 사본, 없으면(사본 정리) 원본 Uri. */
fun Job.videoUri(): Uri = videoPath?.let(::File)?.takeIf { it.isFile }?.let(Uri::fromFile) ?: Uri.parse(sourceUri)
