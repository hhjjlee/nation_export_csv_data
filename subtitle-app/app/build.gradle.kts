import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// 소리 꺼내기용 작은 FFmpeg(소리만). 저장소 밖(.ffmpeg-android, git에 넣지 않음)에 한 번 만들어 두고 다시 쓴다.
val ffmpegDir = rootProject.layout.projectDirectory.dir(".ffmpeg-android")

android {
    namespace = "com.subtitlemaker.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.subtitlemaker.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 29
        versionName = "1.0.28"
        // 앱 이름(홈 화면·앱 안 제목): "동영상자막생성기-v" + 버전. 버전을 올리면 이름도 함께 바뀐다.
        resValue("string", "app_name", "동영상자막생성기-v$versionName")
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    ndkVersion = "30.0.16248370"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }

    defaultConfig {
        externalNativeBuild {
            cmake {
                // 소리 꺼내기용 FFmpeg(buildFfmpeg 작업이 만든다).
                arguments += "-DFFAUDIO_DIR=${ffmpegDir.asFile.absolutePath}"
            }
        }
    }

    // 서명키는 공개 저장소에 두지 않는다. ~/.gradle/gradle.properties에 아래 속성이 있을 때만 릴리스에 서명한다.
    val keystorePath = providers.gradleProperty("subtitle.keystore").orNull
    if (keystorePath != null) {
        signingConfigs {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.gradleProperty("subtitle.keystore.password").get()
                keyAlias = providers.gradleProperty("subtitle.key.alias").get()
                keyPassword = providers.gradleProperty("subtitle.key.password").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    // ffmpeg 프로그램을 실행하려면 네이티브 라이브러리가 설치 때 파일로 풀려 있어야 한다.
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    packaging {
        resources {
            excludes += setOf("META-INF/*.md", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime.ktx)
    implementation(libs.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.anthropic.java)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

// FFmpeg 소스를 내려받아(SHA-256 확인) arm64 정적 라이브러리로 만든다. 이미 있으면 바로 끝난다.
val buildFfmpeg by tasks.registering(Exec::class) {
    val script = file("src/main/cpp/ffaudio/build-ffmpeg.sh")
    val sdkDir = androidComponents.sdkComponents.sdkDirectory
    val ndkVersion = android.ndkVersion
    val out = ffmpegDir.dir("arm64-v8a").asFile
    inputs.file(script)
    inputs.file(file("src/main/cpp/ffaudio/ffbinder.c"))
    outputs.dir(out)
    executable = "bash"
    doFirst {
        args(script.absolutePath, sdkDir.get().asFile.resolve("ndk/$ndkVersion").absolutePath, out.absolutePath)
    }
}
// FFmpeg 공유 라이브러리와 ffmpeg 프로그램(libffmpeg.so)을 앱의 네이티브 라이브러리로 넣는다.
val ffmpegJniLibs = layout.buildDirectory.dir("generated/ffmpegJniLibs")
val copyFfmpegLibs by tasks.registering(Sync::class) {
    dependsOn(buildFfmpeg)
    val src = ffmpegDir.dir("arm64-v8a").asFile
    from(File(src, "lib")) { include("*.so") }
    from(File(src, "bin/ffmpeg")) { rename { "libffmpeg.so" } }
    into(ffmpegJniLibs.map { it.dir("arm64-v8a") })
}
android.sourceSets.getByName("main").jniLibs.directories.add(ffmpegJniLibs.get().asFile.absolutePath)
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(copyFfmpegLibs) }
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") || it.name.startsWith("generateJsonModel") }
    .configureEach { dependsOn(buildFfmpeg) }
