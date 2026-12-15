package com.photorenamer.desktop.shell

import com.photorenamer.app.media.ImageTypes
import com.photorenamer.app.ui.gallery.GalleryViewModel
import com.photorenamer.desktop.files.FolderGateway.Source
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * 밖에서 받은 것(실행 인자, 창에 끌어다 놓은 것, 탐색기 "보내기")을 무엇으로 보여 줄지 정한 결과.
 * 받았다고 해서 이름이 바뀌거나 AI로 가는 것은 없다. 목록에 보여 줄 뿐이다.
 */
data class Intake(
    val source: Source,
    /** 이미지가 아니라서(또는 없는 파일이라서) 뺀 수. */
    val notImages: Int = 0,
    /** 한 번에 받을 수 있는 장수를 넘어서 뺀 수. */
    val overLimit: Int = 0,
    /** 열지 않은 폴더 수. */
    val foldersLeft: Int = 0,
) {
    /** 빠진 것이 있으면 한 번 알려 줄 말. */
    val notice: String?
        get() {
            val parts = buildList {
                if (source == Source.None && notImages + overLimit + foldersLeft > 0) add("사진으로 열 수 있는 파일이 없어요.")
                if (notImages > 0) add("이미지가 아닌 ${notImages}개는 뺐어요.")
                if (overLimit > 0) add("한 번에 ${GalleryViewModel.MAX_SELECTION}장까지라 ${overLimit}장은 뺐어요.")
                if (foldersLeft > 0) add("폴더 ${foldersLeft}개는 열지 않았어요.")
            }
            return parts.joinToString(" ").ifEmpty { null }
        }
}

/**
 * 폴더 하나만 오면 그 폴더를 연다. 파일이 하나라도 오면 이미지 파일만(온 순서로, 100장까지) 받고 폴더는 열지 않는다.
 * 폴더만 여럿 오면 첫 폴더를 연다. 받을 것이 없으면 [Source.None].
 */
fun intakeOf(paths: List<Path>): Intake {
    val all = paths.map { it.toAbsolutePath().normalize() }.distinct()
    val folders = all.filter { Files.isDirectory(it) }
    val others = all - folders.toSet()
    if (others.isEmpty()) {
        val first = folders.firstOrNull() ?: return Intake(Source.None)
        return Intake(Source.Folder(first), foldersLeft = folders.size - 1)
    }
    val images = others.filter { isImage(it) }
    val taken = images.take(GalleryViewModel.MAX_SELECTION)
    return Intake(
        source = if (taken.isEmpty()) Source.None else Source.Files(taken),
        notImages = others.size - images.size,
        overLimit = images.size - taken.size,
        foldersLeft = folders.size,
    )
}

/** 실행 인자로 받은 글을 경로로 읽는다. 경로가 될 수 없는 글과 옵션(`--`로 시작)은 버린다. */
fun intakeOfArgs(args: List<String>): Intake = intakeOf(
    args.filter { it.isNotBlank() && !it.startsWith("--") }.mapNotNull {
        try {
            Path.of(it)
        } catch (e: InvalidPathException) {
            null
        }
    },
)

private fun isImage(file: Path): Boolean =
    ImageTypes.mimeOf(file.fileName?.toString().orEmpty().substringAfterLast('.', "")) != null && Files.isRegularFile(file)
