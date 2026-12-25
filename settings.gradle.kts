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
