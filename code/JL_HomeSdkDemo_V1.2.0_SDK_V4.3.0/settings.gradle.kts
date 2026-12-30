pluginManagement {
    repositories {
        //国内镜像
        maven { url=uri("https://jitpack.io") }
        maven { url=uri("https://maven.aliyun.com/repository/central")}
        maven { url=uri("https://maven.aliyun.com/repository/gradle-plugin")}
        maven { url=uri("https://maven.aliyun.com/repository/public")}
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        //国内镜像
        maven { url=uri("https://jitpack.io") }
        maven { url=uri("https://maven.aliyun.com/repository/central")}
        maven { url=uri("https://maven.aliyun.com/repository/gradle-plugin")}
        maven { url=uri("https://maven.aliyun.com/repository/public")}

        google()
        mavenCentral()
    }
}

include(":app")
rootProject.name = "JL_HomeSdkDemo"

// 外发源码：使用 app/libs 下的 jl_bluetooth_rcsp AAR
val jlSdkAar = File(settingsDir, "app/libs").listFiles { file ->
    file.isFile && file.extension.equals("aar", true) &&
            file.name.startsWith("jl_bluetooth_rcsp", true)
}?.maxByOrNull { it.lastModified() }
    ?: throw GradleException("app/libs 下缺少 jl_bluetooth_rcsp_Vxxx.aar")
gradle.extensions.extraProperties.set("jlSdkAarFile", jlSdkAar)
