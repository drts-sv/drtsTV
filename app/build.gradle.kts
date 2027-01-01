import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val gitHash: String = try {
    // читаем .git напрямую: запуск git из Gradle на Windows молча падал и давал "unknown"
    val gitDir = File(rootDir, ".git")
    var head = File(gitDir, "HEAD").readText().trim()
    if (head.startsWith("ref:")) {
        val ref = head.removePrefix("ref:").trim()
        val f = File(gitDir, ref)
        head = if (f.exists()) f.readText().trim() else {
            val packed = File(gitDir, "packed-refs")
            if (packed.exists()) packed.readLines().firstOrNull { it.endsWith(" $ref") }?.substringBefore(" ") ?: "" else ""
        }
    }
    head.take(7).ifBlank { "unknown" }
} catch (e: Exception) { "unknown" }

val buildDate: String = SimpleDateFormat("dd.MM.yyyy", Locale.US).format(Date())

android {
    namespace = "com.drts.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.drts.tv"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "1.0.4"
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        buildConfigField("String", "BUILD_DATE", "\"$buildDate\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // личный сайдлоад-проект: release подписывается тем же debug-ключом,
            // чтобы APK из GitHub Releases ставился поверх установленной сборки
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Media3: HLS + MPEG-TS для IPTV-потоков.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")

    // QR на экране «ввод с телефона» (чистая Java, без android-зависимостей).
    implementation("com.google.zxing:core:3.5.3")
}
