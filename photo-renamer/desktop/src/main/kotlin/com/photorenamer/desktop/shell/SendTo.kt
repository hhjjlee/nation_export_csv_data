package com.photorenamer.desktop.shell

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * 탐색기의 "보내기" 메뉴에 이 앱을 넣고 뺀다. 넣는다는 것은 사용자의 SendTo 폴더에 바로 가기 파일 하나를 만드는 것이고,
 * 빼면 그 파일만 지운다. 윈도우의 다른 설정(레지스트리 등)은 건드리지 않는다.
 * [maker]는 [link] 자리에 실행 파일을 가리키는 바로 가기를 만든다(이미 있으면 고쳐 쓴다). 만들지 못하면 예외를 던진다.
 */
class SendTo(sendToDir: Path, private val exe: Path, private val maker: (link: Path, target: Path) -> Unit) {
    val link: Path = sendToDir.resolve(LINK_NAME)

    fun installed(): Boolean = Files.exists(link)

    /** 바로 가기를 만든다(이미 있으면 지금 실행 파일을 가리키게 고친다). 만들어졌으면 true. */
    fun install(): Boolean = try {
        link.parent?.let { Files.createDirectories(it) }
        maker(link, exe)
        installed()
    } catch (e: Exception) {
        false
    }

    fun remove() {
        try {
            Files.deleteIfExists(link)
        } catch (e: IOException) {
            // 지우지 못하면 메뉴에 남아 있을 뿐이다. 화면은 installed()로 실제 상태를 보여 준다.
        }
    }

    companion object {
        const val LINK_NAME = "사진 이름 정리.lnk"
    }
}

/**
 * 이 PC에서 쓸 "보내기" 설정. 윈도우가 아니거나, 실행 파일(PhotoRenamer.exe)로 뜬 것이 아니라서 가리킬 곳을 모르면 null.
 * [appPath]는 설치된 앱이 알려 주는 자기 실행 파일의 경로다.
 */
fun defaultSendTo(
    osName: String = System.getProperty("os.name").orEmpty(),
    env: (String) -> String? = System::getenv,
    appPath: String? = System.getProperty("jpackage.app-path"),
): SendTo? {
    if (!osName.startsWith("Windows") || appPath.isNullOrBlank()) return null
    val appData = env("APPDATA")?.takeIf { it.isNotBlank() } ?: return null
    return SendTo(Path.of(appData).resolve("Microsoft").resolve("Windows").resolve("SendTo"), Path.of(appPath), ShellLinks::create)
}
