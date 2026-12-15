package com.photorenamer.desktop.store

import java.nio.file.Path

/** 설정과 기록을 두는 곳. 사진 폴더에는 아무것도 만들지 않는다. */
object AppDirs {
    /** 이 환경 변수가 있으면 그곳을 쓴다(테스트와 자기 점검용). */
    const val OVERRIDE = "PHOTO_RENAMER_DATA"

    /** 윈도우: `%APPDATA%\PhotoRenamer`. 그 밖: `~/.config/photo-renamer`. */
    fun dataDir(env: (String) -> String?, osName: String, home: Path): Path {
        env(OVERRIDE)?.takeIf { it.isNotBlank() }?.let { return Path.of(it) }
        if (!osName.startsWith("Windows")) return home.resolve(".config").resolve("photo-renamer")
        val appData = env("APPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it) } ?: home.resolve("AppData").resolve("Roaming")
        return appData.resolve("PhotoRenamer")
    }

    fun dataDir(): Path = dataDir(System::getenv, System.getProperty("os.name").orEmpty(), Path.of(System.getProperty("user.home")))
}
