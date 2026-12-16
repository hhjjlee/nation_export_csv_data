package com.photorenamer.desktop.files

import com.photorenamer.app.media.ImageTypes
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.rename.RenameExecutor
import com.photorenamer.app.rename.UserFacingError
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * PC의 폴더를 갤러리처럼 다룬다. 파일은 제자리에서 이름만 바뀐다: 다른 폴더로 옮기지 않고, 내용을 고치지 않고,
 * 이미 있는 파일을 덮어쓰지 않는다. 파일을 읽고 쓰는 일은 모두 [io]에서 한다.
 */
class FolderGateway(
    private val meta: PhotoMetaReader,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val facts: FileFactsReader = RealFileFacts,
    /** 파일 이름을 실제로 바꾸는 일. 이미 있는 이름이면 실패해야 한다. */
    private val mover: (from: Path, to: Path) -> Unit = ::moveWithoutOverwriting,
) : MediaGateway {
    /** 지금 무엇을 보여 주고 있는지. */
    sealed interface Source {
        data object None : Source

        /** 폴더 하나: 그 폴더 바로 안의 이미지. */
        data class Folder(val path: Path) : Source

        /** 끌어다 놓았거나 "보내기"로 받은 파일들. */
        data class Files(val paths: List<Path>) : Source
    }

    private val _source = MutableStateFlow<Source>(Source.None)
    val source: StateFlow<Source> = _source.asStateFlow()

    /** 지금까지 찾아낸 사진의 자리: 주소 → 지금 있는 곳(이름을 바꾼 것과, 폴더를 훑어 찾아낸 것). */
    private val moved = ConcurrentHashMap<String, Path>()

    /** 한 번 읽은 사진 정보. 파일이 그대로면(표시와 수정 시각이 같으면) 다시 열지 않는다. */
    private val metaCache = ConcurrentHashMap<Path, Pair<FileFacts, PhotoMeta>>()

    // 사진이 수천 장인 폴더에서도 오래 걸리지 않게 몇 갈래로 나눠 읽는다.
    private val readers = io.limitedParallelism(READERS)

    fun show(source: Source) {
        if (_source.value != source) metaCache.clear()
        _source.value = source
    }

    override suspend fun listPhotos(): List<Photo> = withContext(io) {
        val files = when (val s = _source.value) {
            Source.None -> emptyList()
            is Source.Folder -> imagesIn(s.path)
            is Source.Files -> s.paths.map(::absolute)
        }
        val photos = coroutineScope {
            files.chunked(CHUNK).map { chunk ->
                async(readers) {
                    chunk.mapNotNull { file ->
                        ensureActive()
                        photoAt(file, uri = null)
                    }
                }
            }.awaitAll().flatten()
        }
        photos.sortedWith(compareByDescending<Photo> { it.shownMs }.thenBy { it.name })
    }

    override suspend fun find(uri: String): Photo? = withContext(io) { locate(uri)?.let { photoAt(it, uri) } }

    /** 그 사진이 지금 있는 곳. 없으면 null. 파일을 읽으므로 화면을 그리는 스레드에서 부르지 않는다. */
    fun pathOf(uri: String): Path? = locate(uri)

    /** 내용이 PC에 없고 클라우드에만 있는 파일인지. 그런 파일은 사용자가 이름 제안을 청하기 전에는 열지 않는다. */
    fun isOnlineOnly(uri: String): Boolean = try {
        locate(uri)?.let(facts::read)?.onlineOnly == true
    } catch (e: UserFacingError) {
        false
    }

    /**
     * 사용자가 이름 제안을 청한 사진들의 촬영 시각을 채운다. 클라우드에만 있어 폴더를 열 때는 읽지 않았던 사진을 이제 연다
     * (이때 내려받기가 시작된다). 그 밖의 사진과 찾을 수 없는 사진은 그대로 돌려준다.
     */
    suspend fun withTakenDates(photos: List<Photo>): List<Photo> = withContext(io) {
        coroutineScope {
            photos.map { photo ->
                async(readers) {
                    if (photo.takenMs != null) return@async photo
                    val file = try {
                        locate(photo.uri)
                    } catch (e: UserFacingError) {
                        null
                    }
                    if (file == null || facts.read(file)?.onlineOnly != true) photo else photo.copy(takenMs = meta.read(file).takenMs)
                }
            }.awaitAll()
        }
    }

    override suspend fun findById(id: Long): Photo? = null

    override suspend fun namesInFolder(folderKey: String): Set<String> = withContext(io) {
        Files.newDirectoryStream(Path.of(folderKey)).use { entries ->
            entries.mapTo(HashSet()) { it.fileName.toString().lowercase(Locale.ROOT) }
        }
    }

    override suspend fun rename(uri: String, newName: String): String = withContext(io) {
        val from = locate(uri) ?: throw UserFacingError(RenameExecutor.MISSING)
        val folder = from.parent
        WindowsNames.refusal(folder, newName)?.let { throw UserFacingError(it) }
        val to = folder.resolve(newName)
        if (to.parent != folder) throw UserFacingError("파일은 같은 폴더 안에서만 이름을 바꿀 수 있어요.")
        try {
            mover(from, to)
        } catch (e: FileAlreadyExistsException) {
            throw UserFacingError("같은 이름의 파일이 이미 있어요.", e)
        } catch (e: NoSuchFileException) {
            throw UserFacingError(RenameExecutor.MISSING, e)
        } catch (e: AccessDeniedException) {
            throw UserFacingError("이 파일을 바꿀 권한이 없어요.", e)
        } catch (e: FileSystemException) {
            throw UserFacingError("다른 프로그램이 쓰고 있거나 바꿀 수 없는 파일이에요.", e)
        }
        moved[uri] = to
        metaCache.remove(from)?.let { metaCache[to] = it }
        _source.update { s -> if (s is Source.Files) Source.Files(s.paths.map { if (absolute(it) == from) to else it }) else s }
        // 윈도우가 실제로 붙인 이름(대소문자 등)을 돌려준다.
        try {
            to.toRealPath(LinkOption.NOFOLLOW_LINKS).fileName.toString()
        } catch (e: IOException) {
            newName
        }
    }

    override suspend fun findByName(name: String, size: Long?): List<Photo> = emptyList()

    override suspend fun saveCopy(sourceUri: String, name: String): Photo =
        throw UnsupportedOperationException("윈도우에서는 사본을 만들지 않고 제자리에서 이름만 바꾼다")

    private fun absolute(p: Path): Path = p.toAbsolutePath().normalize()

    /** 폴더 바로 안의 이미지 파일들(하위 폴더는 보지 않는다). */
    private fun imagesIn(folder: Path): List<Path> {
        val dir = absolute(folder)
        if (!Files.isDirectory(dir)) throw UserFacingError(FOLDER_GONE)
        return try {
            Files.newDirectoryStream(dir).use { entries ->
                entries.filter { ImageTypes.mimeOf(it.fileName.toString().substringAfterLast('.', "")) != null }
            }
        } catch (e: AccessDeniedException) {
            throw UserFacingError("이 폴더를 볼 권한이 없어요.", e)
        } catch (e: IOException) {
            throw UserFacingError(FOLDER_GONE, e)
        }
    }

    /** [file]을 사진 한 장으로. 보통 파일이 아니면 null. [uri]를 주면 그 주소를 그대로 단다(이름이 바뀐 뒤에도 같은 주소). */
    private fun photoAt(file: Path, uri: String?): Photo? {
        val f = facts.read(file) ?: return null
        val folder = file.parent ?: return null
        val name = file.fileName.toString()
        return Photo(
            uri = uri ?: FileRef(folder.toString(), name, f.createdMs, f.size).encode(),
            name = name,
            folderKey = folder.toString(),
            albumName = folder.fileName?.toString() ?: folder.toString(),
            takenMs = metaOf(file, f).takenMs,
            modifiedSec = f.modifiedMs / 1000,
            addedSec = f.createdMs / 1000,
        )
    }

    private fun metaOf(file: Path, f: FileFacts): PhotoMeta {
        // 클라우드에만 있는 파일은 열면 내려받기가 시작된다. 폴더를 연 것만으로 그렇게 되지 않게 한다.
        if (f.onlineOnly) return PhotoMeta(null)
        metaCache[file]?.let { (seen, m) -> if (seen == f) return m }
        return meta.read(file).also { metaCache[file] = f to it }
    }

    /**
     * 그 주소의 사진이 지금 있는 곳을 찾는다.
     * ① 이번 실행에서 이름을 바꾼 기억 ② 적힌 이름의 파일이 표시와 맞으면 그것 ③ 폴더에서 표시가 맞는 파일이 정확히 하나면 그것.
     * 그 밖에는 null: 틀린 파일을 건드리느니 못 찾은 것으로 한다. 폴더에 닿을 수 없으면 "없다"고 단정하지 않고 실패로 알린다.
     */
    private fun locate(uri: String): Path? {
        val ref = FileRef.decode(uri) ?: return null
        val folder = try {
            Path.of(ref.folder)
        } catch (e: InvalidPathException) {
            return null
        }
        fun isIt(p: Path): Boolean = facts.mark(p)?.let { it.createdMs == ref.createdMs && it.size == ref.size } == true

        moved[uri]?.let { p -> if (isIt(p)) return p else moved.remove(uri) }
        if (!Files.isDirectory(folder)) throw UserFacingError(FOLDER_GONE)
        val named = try {
            folder.resolve(ref.name)
        } catch (e: InvalidPathException) {
            null
        }
        if (named != null && isIt(named)) return named
        val same = try {
            Files.newDirectoryStream(folder).use { entries -> entries.asSequence().filter(::isIt).take(2).toList() }
        } catch (e: IOException) {
            throw UserFacingError(FOLDER_GONE, e)
        }
        // 폴더를 훑어 찾아낸 자리는 기억해 둔다. 되돌릴 사진마다 폴더를 다시 훑으면 사진이 많은 폴더에서 아주 느리다.
        return same.singleOrNull()?.also { moved[uri] = it }
    }

    private companion object {
        const val READERS = 4
        const val CHUNK = 64
        const val FOLDER_GONE = "폴더를 열 수 없어요. 폴더가 지워졌거나 드라이브가 빠졌는지 확인해 주세요."
    }
}

/**
 * 같은 폴더 안에서 이름을 바꾼다. [to]가 이미 있으면 덮어쓰지 않고 [FileAlreadyExistsException]을 던진다.
 * 다만 대소문자만 바꾸는 경우(윈도우에서는 [to]가 곧 그 파일 자신이다)는 자기 자신의 이름을 고쳐 쓰는 것이라 허용한다.
 */
fun moveWithoutOverwriting(from: Path, to: Path) {
    val caseOnly = from.fileName.toString() != to.fileName.toString() &&
        from.fileName.toString().equals(to.fileName.toString(), ignoreCase = true) &&
        Files.exists(to, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(from, to)
    if (caseOnly) Files.move(from, to, StandardCopyOption.ATOMIC_MOVE) else Files.move(from, to)
}
