import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    // AGP 9 起 Kotlin 由 AGP 内置（android.builtInKotlin 默认 true），
    // 不能再应用 org.jetbrains.kotlin.android，kapt 改用 AGP 自带的 legacy-kapt
    alias(libs.plugins.legacy.kapt)
    // 同声传译 AST v2 使用 protobuf 二进制协议
    alias(libs.plugins.protobuf)
}

/*
 * 流媒体功能编译开关
 *
 * streaming.enabled（默认 true）只表达“是否希望编译流媒体”；真正生效还需要
 * jl_bluetooth_rcsp AAR 包含流媒体 API。缺流媒体 API 时降级为关闭并输出 WARNING，
 * 保证默认构建不会因为 SDK 版本不同而失败。
 */
val streamingRequested = providers.gradleProperty("streaming.enabled")
    .map { it.toBooleanStrict() }
    .getOrElse(true)
val jlSdkAar = rootProject.gradle.extensions.extraProperties
    .takeIf { it.has("jlSdkAarFile") }?.get("jlSdkAarFile") as? File

/**
 * 判断 AAR 内是否包含指定的 class 条目。
 * AAR 是 zip，class 全在该 zip 里的 classes.jar（又一个 zip），先解出来再查条目。
 */
fun aarContainsClasses(aar: File, classEntries: List<String>): Boolean {
    val classesJar = File.createTempFile("jl_bluetooth_rcsp-", "-classes.jar")
    return try {
        val hasClassesJar = ZipFile(aar).use { aarZip ->
            val classesEntry = aarZip.getEntry("classes.jar")
            if (classesEntry == null) {
                false
            } else {
                aarZip.getInputStream(classesEntry).use { input ->
                    classesJar.outputStream().use { output -> input.copyTo(output) }
                }
                true
            }
        }
        hasClassesJar && ZipFile(classesJar).use { jar ->
            classEntries.all { jar.getEntry(it) != null }
        }
    } catch (e: IOException) {
        logger.warn("[Streaming] 读取 AAR 失败：$aar", e)
        false
    } finally {
        classesJar.delete()
    }
}

val jlSdkSource = when {
    jlSdkAar != null -> "aar:$jlSdkAar"
    else -> "none"
}
val sdkStreamingMarkers = listOf(
    "src/main/java/com/jieli/bluetooth/bean/command/streaming/StreamingCtrlCmd.java",
    "src/main/java/com/jieli/bluetooth/impl/rcsp/streaming/StreamingTransferImpl.java",
    "src/main/java/com/jieli/bluetooth/interfaces/rcsp/streaming/IStreamingTransfer.java"
)
// 与上面的源码标记一一对应的编译产物类名（AAR 中只能用类条目判断）
val sdkStreamingClassMarkers = listOf(
    "com/jieli/bluetooth/bean/command/streaming/StreamingCtrlCmd.class",
    "com/jieli/bluetooth/impl/rcsp/streaming/StreamingTransferImpl.class",
    "com/jieli/bluetooth/interfaces/rcsp/streaming/IStreamingTransfer.class"
)
val sdkSupportsStreaming = when {
    jlSdkAar != null -> aarContainsClasses(jlSdkAar, sdkStreamingClassMarkers)
    else -> false
}
val streamingEnabled = streamingRequested && sdkSupportsStreaming
if (streamingRequested && !sdkSupportsStreaming) {
    logger.warn(
        "[Streaming] streaming.enabled=true，但 $jlSdkSource 不含流媒体 API，" +
                "已自动关闭流媒体功能。请切换到含流媒体 API 的 jl_bluetooth_rcsp 版本：" +
                "源码模式切换 SDK 分支，或使用含流媒体 API 的 jl_bluetooth_rcsp_Vxxx.aar。"
    )
}
logger.lifecycle(
    "[Streaming] enabled=$streamingEnabled (requested=$streamingRequested, " +
            "sdkSupportsStreaming=$sdkSupportsStreaming, sdkSource=$jlSdkSource)"
)

android {
    namespace = "com.jieli.bt.sdk"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.jieli.bt.sdk"
        minSdk = 24
        targetSdk = 37
        versionCode = 150
        versionName = "1.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // 流媒体功能实际是否编译（可能因 SDK 缺少流媒体 API 自动降级为 false）
        buildConfigField("boolean", "STREAMING_ENABLED", streamingEnabled.toString())
        if (streamingEnabled) {
            // ffmpeg-kit 只提供 armeabi-v7a / arm64-v8a 的 native 库，限制打包 ABI 避免运行期加载失败
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        // AGP 9 起默认 Java 版本由 8 提升到 11，与 HealthAide 保持一致
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    // 流媒体源码与资源按开关二选一加入 source set：
    // - full：完整流媒体实现 + 全部流媒体源码/布局
    // - stub：StreamingFeature 空实现，保证公共代码可编译且不暴露入口
    // 注意：AGP 9 的 java source set 过滤 **/*.java，.kt 文件必须通过 kotlin.srcDir 加入。
    sourceSets.getByName("main").apply {
        val streamingSrcDir =
            if (streamingEnabled) "src/streaming/full/java" else "src/streaming/stub/java"
        check(file(streamingSrcDir).isDirectory) { "缺少流媒体入口源码目录：$streamingSrcDir" }
        java.srcDir(streamingSrcDir)
        kotlin.srcDir(streamingSrcDir)
        if (streamingEnabled) {
            res.srcDir("src/streaming/full/res")
        }
    }

    if (streamingEnabled) {
        packaging {
            jniLibs {
                // ffmpeg-kit 与其他 native 库可能同时携带 libc++_shared.so，合并时保留其一
                pickFirsts += listOf("lib/**/libc++_shared.so")
            }
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

// AGP 9 内置 Kotlin：原 android.kotlinOptions 已移除，jvmTarget 改由 kotlin.compilerOptions 设置
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

// 同声传译 AST v2：proto 只生成 lite 版 Java 类，配合 protobuf-javalite 缩小包体
protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:3.25.5"
    }
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                create("java") {
                    option("lite")
                }
            }
        }
    }
}

// Gradle 9 移除了 archivesBaseName，改用 base.archivesName（保持 APK 命名规则不变）
base {
    archivesName.set(
        getAppName(
            "JL_HomeSdkDemo",
            android.defaultConfig.versionName!!,
            android.defaultConfig.versionCode!!
        )
    )
}

fun getSystemTime(): String {
    val timeFormat = SimpleDateFormat("yyyyMMdd", Locale.ENGLISH)
    return timeFormat.format(Calendar.getInstance().time)
}

fun getAppName(prefix: String, versionName: String, versionCode: Int): String {
    if (versionName.contains("beta")) {
        return "${prefix}_V${versionName}_${versionCode}_${getSystemTime()}"
    }
    return "${prefix}_V${versionName}_${versionCode}"
}

dependencies {

    // 关闭流媒体时剔除仅流媒体使用的 ffmpeg（约 15 MB）
    implementation(
        fileTree(Pair("include", "*.aar"), Pair("dir", "libs")).apply {
            // jl_bluetooth_rcsp 由下面的 SDK 来源统一引入（源码模块或 AAR），这里排除避免重复打包
            exclude("jl_bluetooth_rcsp*.aar")
            if (!streamingEnabled) exclude("ffmpeg-kit-*.aar")
        }
    )
    implementation(fileTree(Pair("include", "*.jar"), Pair("dir", "libs")))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.legacy.support.v4)
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.fragment.ktx)
    // 摄像头预览与实时分析（推送流媒体页的摄像头推流）
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)

    //RecyclerView通用适配器模板库
    implementation(libs.baserecyclerviewadapterhelper)
    //各种加载动画
    implementation(libs.library)
    //权限库
    implementation(libs.permissionsdispatcher)
    kapt(libs.permissionsdispatcher.processor)
    //json解析库
    implementation(libs.gson)
    //同声传译 AST v2 protobuf 运行时
    implementation(libs.protobuf.javalite)

    //引入网络库
    implementation(libs.okhttp)

    //引入zxing二维码库
    implementation(libs.zxing.lite)

    // ffmpeg-kit 异常处理库（ffmpeg-kit AAR 运行期依赖，仅开启流媒体时需要）
    if (streamingEnabled) {
        implementation("com.arthenica:smart-exception-java:0.2.1")
    }
        // 外发源码使用 app/libs 下的 jl_bluetooth_rcsp AAR
    jlSdkAar?.let { implementation(files(it)) }
}
