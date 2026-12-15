import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// 윈도우 11용 앱. 화면은 Compose Desktop으로 그린다.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    // 그림을 그리는 부품(Skia)은 윈도우 x64·ARM용이 함께 딸려 온다.
    implementation(libs.cmp.ui)
    implementation(libs.cmp.foundation)
    implementation(libs.cmp.material3)
    // 화면을 그리는 스레드에서 화면 로직(ViewModel)이 돌게 한다.
    implementation(libs.kotlinx.coroutines.swing)
    // 사진 안에 적힌 촬영 시각과 회전 값을 읽는다.
    implementation(libs.metadata.extractor)
    // 윈도우의 사용자 계정으로 API 키를 암호화한다(DPAPI).
    implementation(libs.jna.platform)

    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.cmp.ui.test.junit4)
}

tasks.withType<Test>().configureEach {
    // 리눅스에서 테스트할 때: 로캘이 정해져 있지 않으면 자바가 한글 파일 이름을 만들지 못한다. (윈도우는 해당 없음)
    if (!System.getProperty("os.name").startsWith("Windows")) environment("LC_ALL", "C.UTF-8")
}

compose.desktop {
    application {
        mainClass = "com.photorenamer.desktop.MainKt"
        // 설치 파일이 아니라 폴더째로 전달한다: `createDistributable` → build/compose/binaries/main/app/PhotoRenamer.
        // 그 안의 PhotoRenamer.exe를 실행한다. 자바가 함께 들어 있어 따로 설치할 것이 없다.
        nativeDistributions {
            packageName = "PhotoRenamer"
            packageVersion = "1.0.0"
            description = "Photo Renamer"
            vendor = "PhotoRenamer"
            // 필요한 자바 부품을 고르다 빠뜨리는 일이 없게 전부 넣는다(보안 연결, 윈도우 암호화, 그림 형식 등).
            includeAllModules = true
        }
    }
}
