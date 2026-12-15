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

    testImplementation(libs.junit)
    testImplementation(libs.cmp.ui.test.junit4)
}

compose.desktop {
    application {
        mainClass = "com.photorenamer.desktop.MainKt"
    }
}
