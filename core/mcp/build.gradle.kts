import org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask

plugins {
    alias(libs.plugins.androidLibrary)
}

android {
    namespace = "com.fluxplayer.app.core.mcp"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.android.jvm.get().toInt())
        targetCompatibility = JavaVersion.toVersion(libs.versions.android.jvm.get().toInt())
    }
}

dependencies {
    implementation(libs.nanohttpd)
    implementation(libs.androidx.media3.common)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit4)
    testImplementation(libs.orgjson)
    testImplementation(libs.okhttp.core)
    testImplementation(libs.kotlinx.coroutines.test)
}

// AGP 内置 Kotlin 的源码需要显式纳入格式检查。
listOf("runKtlintCheckOverKotlinScripts", "runKtlintFormatOverKotlinScripts").forEach { name ->
    tasks.named<BaseKtLintCheckTask>(name) {
        source(fileTree("src") { include("**/*.kt") })
    }
}
