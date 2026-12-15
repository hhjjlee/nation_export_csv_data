package com.photorenamer.desktop.files

import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneId
import java.util.TimeZone

/**
 * 사진 파일에 적힌 촬영 시각과 회전 값을 읽는다. 촬영 시각은 보통 시간대 없이 적혀 있어서 [zone]의 시각으로 본다.
 * 읽을 수 없거나 값이 이상하면 기본값(촬영 시각 없음, 회전 없음)을 준다.
 */
class ExifMetaReader(private val zone: ZoneId = ZoneId.systemDefault()) : PhotoMetaReader {
    override fun read(file: Path): PhotoMeta = try {
        val meta = Files.newInputStream(file).use { ImageMetadataReader.readMetadata(it) }
        val taken = meta.getFirstDirectoryOfType(ExifSubIFDDirectory::class.java)?.getDateOriginal(TimeZone.getTimeZone(zone))?.time
        val turn = meta.getFirstDirectoryOfType(ExifIFD0Directory::class.java)?.getInteger(ExifIFD0Directory.TAG_ORIENTATION)
        PhotoMeta(taken?.takeIf { it > 0 }, turn?.takeIf { it in 1..8 } ?: 1)
    } catch (e: Exception) {
        PhotoMeta(null, 1)
    } catch (e: LinkageError) {
        PhotoMeta(null, 1)
    }
}
