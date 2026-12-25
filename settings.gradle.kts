pluginManagement {
    repositories {
        if (System.getenv("SP_MAVEN_MIRRORS") != "0") {
            maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
            maven { url = uri("https://maven.aliyun.com/repository/central") }
            maven { url = uri("https://maven.aliyun.com/repository/google") }
        }
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (System.getenv("SP_MAVEN_MIRRORS") != "0") {
            maven { url = uri("https://maven.aliyun.com/repository/central") }
            maven { url = uri("https://maven.aliyun.com/repository/google") }
        }
        mavenCentral()
        google()
    }
}

rootProject.name = "silverpalace-auto-next"

include(":core", ":vision-core")

val hasAndroidSdk = !System.getenv("ANDROID_HOME").isNullOrBlank() ||
    !System.getenv("ANDROID_SDK_ROOT").isNullOrBlank() ||
    file("local.properties").takeIf { it.exists() }?.readText()?.contains("sdk.dir") == true ||
    providers.gradleProperty("includeAndroid").orNull == "true"

if (hasAndroidSdk) {
    include(":driver", ":app")
}
