import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val gitShortHash: String = runCatching {
    val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
        .directory(rootProject.projectDir)
        .redirectErrorStream(true)
        .start()
    val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
    if (proc.waitFor() == 0 && out.isNotBlank()) out else "nogit"
}.getOrDefault("nogit")

val buildTimeStr: String = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())

android {
    namespace = "com.e02.baidubridge.lsposed"
    compileSdk = 34

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.e02.baidubridge.lsposed"
        minSdk = 28
        targetSdk = 28
        versionCode = 1
        versionName = "0.2.0"
        buildConfigField("String", "BUILD_GIT_HASH", "\"$gitShortHash\"")
        buildConfigField("String", "BUILD_TIME", "\"$buildTimeStr\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
    compileOnly("de.robv.android.xposed:api:82")
}
