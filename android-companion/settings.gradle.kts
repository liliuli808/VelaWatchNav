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
        // 高德 navi-3dmap 10.x 合包只发布在阿里云镜像
        maven("https://maven.aliyun.com/repository/public")
        flatDir {
            dirs("app/libs")
        }
    }
}

rootProject.name = "VelaNavCompanion"
include(":app")
