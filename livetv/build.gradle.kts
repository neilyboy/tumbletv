import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val releaseStoreFile = System.getenv("TUMBLETV_KEYSTORE_FILE") ?: keystoreProps.getProperty("storeFile")
val releaseStorePassword = System.getenv("TUMBLETV_STORE_PASSWORD") ?: keystoreProps.getProperty("storePassword")
val releaseKeyAlias = System.getenv("TUMBLETV_KEY_ALIAS") ?: keystoreProps.getProperty("keyAlias")
val releaseKeyPassword = System.getenv("TUMBLETV_KEY_PASSWORD") ?: keystoreProps.getProperty("keyPassword")
val playbackLab = providers.gradleProperty("playbackLab").orNull == "true"

android {
    namespace = "tv.vanilla.live"
    compileSdk = 34

    defaultConfig {
        applicationId = if (playbackLab) "tv.vanilla.live.lab" else "tv.vanilla.live"
        minSdk = 26
        targetSdk = 34
        versionCode = ((System.currentTimeMillis() / 1000 - 1767225600) / 60).toInt()
        versionName = SimpleDateFormat("yyyy.MM.dd.HHmm").format(Date())
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = releaseStorePassword ?: error("TUMBLETV_STORE_PASSWORD or keystore.properties storePassword is required")
                keyAlias = releaseKeyAlias ?: error("TUMBLETV_KEY_ALIAS or keystore.properties keyAlias is required")
                keyPassword = releaseKeyPassword ?: error("TUMBLETV_KEY_PASSWORD or keystore.properties keyPassword is required")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "extractor-names.pro")
            signingConfig = if (playbackLab) signingConfigs.getByName("debug")
                else signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
