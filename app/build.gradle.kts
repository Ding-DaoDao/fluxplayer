import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val releaseKeystorePropsFile = rootProject.file("keystore.properties")
val releaseKeystoreProps = Properties().apply {
    if (releaseKeystorePropsFile.isFile) {
        releaseKeystorePropsFile.inputStream().use(::load)
    }
}

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.fluxplayer.app"
    // 可选择共存测试版运行设备测试，避免覆盖正式版及其数据。
    testBuildType = providers.gradleProperty("testBuildType").getOrElse("debug")

    compileSdk = libs.versions.android.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        applicationId = "com.fluxplayer.app"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 73
        versionName = "0.17.10"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.android.jvm.get().toInt())
        targetCompatibility = JavaVersion.toVersion(libs.versions.android.jvm.get().toInt())
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("${project.rootDir}/app/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }

        val storePath = releaseKeystoreProps.getProperty("storeFile")
            ?: releaseKeystoreProps.getProperty("keystore")
        val storePass = releaseKeystoreProps.getProperty("storePassword")
            ?: releaseKeystoreProps.getProperty("keystorePassword")
        val alias = releaseKeystoreProps.getProperty("keyAlias")
            ?: releaseKeystoreProps.getProperty("alias")
        val keyPass = releaseKeystoreProps.getProperty("keyPassword") ?: storePass
        if (!storePath.isNullOrBlank() && !storePass.isNullOrBlank() && !alias.isNullOrBlank() && !keyPass.isNullOrBlank()) {
            val resolvedStore = file(storePath).let { if (it.isAbsolute) it else rootProject.file(storePath) }
            if (resolvedStore.isFile) {
                create("release") {
                    storeFile = resolvedStore
                    storePassword = storePass
                    keyAlias = alias
                    keyPassword = keyPass
                }
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }

        getByName("debug") {
            isDebuggable = true
        }

        // UI 测试版使用独立包名，可与正式版同时安装。
        create("uiPreview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".uipreview"
            versionNameSuffix = "-ui-preview7-avbox"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks.add("debug")
        }

        create("release-with-debug-signing") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".release"
            matchingFallbacks.add("release")
        }
    }

    splits {
        abi {
            //noinspection WrongGradleMethod
            val isBuildingBundle = gradle.startParameter.taskNames.any { it.lowercase().contains("bundle") }

            isEnable = !isBuildingBundle
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    packaging {
        resources {
            excludes.add("/META-INF/{AL2.0,LGPL2.1}")
            // 排除 BouncyCastle 后量子算法大体积查找表（约 1.1 MB），应用未用到 PQC。
            excludes.add("/org/bouncycastle/pqc/**")
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }

    dependenciesInfo {
        // Disables dependency metadata when building APKs.
        includeInApk = false
        // Disables dependency metadata when building Android App Bundles.
        includeInBundle = false
    }
}

// 显式声明二进制输入与打包输出，内容变化时即使大小相同也会重新复制。
// 优先按 ABI 子目录匹配（openlist-binary/<abi>/libopenlist.so）；根目录单文件仅复制到 arm64-v8a，
// 避免将同一架构的二进制错误复制到其他 ABI 目录导致包体膨胀或非 arm64 设备崩溃。
val openlistAbiPairs = listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64").mapNotNull { abi ->
    val abiSrc = layout.projectDirectory.file("../openlist-binary/$abi/libopenlist.so").asFile
    val fallbackSrc = if (abi == "arm64-v8a") {
        layout.projectDirectory.file("../openlist-binary/libopenlist.so").asFile
    } else {
        null
    }
    val resolvedSrc = when {
        abiSrc.exists() -> abiSrc
        fallbackSrc?.exists() == true -> fallbackSrc
        else -> null
    }
    resolvedSrc?.let { it to layout.projectDirectory.file("src/main/jniLibs/$abi/libopenlist.so").asFile }
}
if (openlistAbiPairs.isNotEmpty()) {
    val syncOpenlistBinary by tasks.registering {
        inputs.files(openlistAbiPairs.map { it.first })
        outputs.files(openlistAbiPairs.map { it.second })
        doLast {
            openlistAbiPairs.forEach { (src, target) ->
                target.parentFile.mkdirs()
                src.copyTo(target, overwrite = true)
            }
        }
    }
    tasks.named("preBuild") {
        dependsOn(syncOpenlistBinary)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(libs.versions.android.jvm.get()))
    }
}

dependencies {
    implementation(project(":core:mcp"))
    implementation(libs.kotlinx.serialization.json)

    implementation(project(":core:common"))
    implementation(project(":core:data"))
    implementation(project(":core:media"))
    implementation(project(":core:model"))
    implementation(project(":core:tingshu"))
    implementation(project(":core:ui"))
    implementation(project(":feature:videopicker"))
    implementation(project(":feature:player"))
    implementation(project(":feature:settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtimeCompose)

    implementation(libs.google.android.material)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.profileinstaller)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    ksp(libs.kotlin.metadata.jvm)
    kspAndroidTest(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.accompanist.permissions)

    implementation(libs.github.anilbeesetti.nextlib.mediainfo)

    testImplementation(libs.junit4)
    testImplementation(libs.orgjson)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(project(":feature:tingshu"))
    androidTestImplementation(project(":core:tingshu"))
    androidTestImplementation(libs.androidx.media3.exoplayer)
    androidTestImplementation(libs.androidx.media3.session)
    androidTestImplementation(libs.androidx.media3.ui)
    androidTestImplementation(libs.okhttp.core)
    androidTestImplementation(project(":core:database"))
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.testManifest)
}
