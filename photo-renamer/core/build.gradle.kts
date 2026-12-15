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
    // 이 모듈의 공개 형(Flow, OkHttpClient, ViewModel 등)에 드러나므로 쓰는 쪽에도 내보낸다.
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.okhttp)
    api(libs.androidx.lifecycle.viewmodel)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)

    // 테스트용 가짜(Fakes)와 MainDispatcherRule. app·desktop의 테스트도 가져다 쓴다.
    testFixturesApi(libs.junit)
    testFixturesApi(libs.kotlinx.coroutines.test)
}
