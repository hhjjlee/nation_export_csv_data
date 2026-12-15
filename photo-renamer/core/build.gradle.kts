import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// 폰 앱(app)과 윈도우 앱(desktop)이 함께 쓰는 부분. 안드로이드에 묶인 것은 여기에 두지 않는다.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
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
    testImplementation(libs.junit)
}
