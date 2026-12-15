pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "photo-renamer"

// core: 폰과 PC가 함께 쓰는 부분, desktop: 윈도우용, app: 안드로이드용
include(":core", ":desktop")
// 윈도우 빌드 서버에는 Android SDK가 없다. -PdesktopOnly를 주면 폰 앱을 빼고 빌드한다.
if (!providers.gradleProperty("desktopOnly").isPresent) include(":app")
