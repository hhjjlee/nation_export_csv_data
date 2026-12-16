import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Windows 11용 자막 만들기(PC 프로그램). 핵심 코드는 :core를 휴대폰 앱과 함께 쓴다.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

version = "1.0.1"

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
    implementation(libs.cmp.desktop)
    implementation(libs.cmp.material3)
    implementation(libs.cmp.material.icons.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.jna.platform)
    // 이 작업 환경(Linux)에서 실행·테스트할 때 쓰는 화면 엔진. Windows 배포판에는 windowsRuntime의 것을 넣는다.
    runtimeOnly(libs.cmp.desktop.linux.x64)
    testImplementation(libs.cmp.desktop.linux.x64)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

/**
 * Windows 배포판의 실행 jar 묶음. 프로그램 의존성(implementation)을 그대로 이어받고, 화면 엔진만 Windows x64용(skiko)을 쓴다.
 * runtimeClasspath와 같은 속성으로 풀어서 라이브러리 버전이 Linux에서 시험한 것과 같게 한다.
 */
val windowsRuntime: Configuration = configurations.create("windowsRuntime") {
    extendsFrom(configurations.implementation.get())
    isCanBeConsumed = false
    val source = configurations.runtimeClasspath.get().attributes
    attributes {
        source.keySet().forEach { key ->
            @Suppress("UNCHECKED_CAST")
            attribute(key as Attribute<Any>, source.getAttribute(key)!!)
        }
    }
}

dependencies {
    windowsRuntime(libs.cmp.desktop.windows.x64)
}

compose.desktop {
    application {
        mainClass = "com.subtitlemaker.desktop.MainKt"
    }
}

tasks.test {
    // 한글 파일 이름을 만들 수 있게(Linux에서 테스트할 때). Windows는 원래 유니코드 경로를 쓴다.
    environment("LC_ALL", "C.UTF-8")
    // 배포판에 넣는 것과 같은 모듈만 든 Java로 시험할 때: TEST_JAVA=<jlink로 만든 java>
    System.getenv("TEST_JAVA")?.let { executable = it }
}

/** 이 작업 환경(Linux)에서 바로 실행해 볼 때 쓰는 jar 모음: build/app-linux. */
tasks.register<Sync>("linuxAppJars") {
    from(tasks.jar)
    from(configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("app-linux"))
}

/** Windows 배포판에 넣을 jar 모음: Linux 화면 엔진을 빼고 Windows 것을 넣는다. build/app-windows. */
tasks.register<Sync>("windowsAppJars") {
    from(tasks.jar)
    from(windowsRuntime)
    into(layout.buildDirectory.dir("app-windows"))
}
