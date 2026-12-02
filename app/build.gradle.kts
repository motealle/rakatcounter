plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}
val releaseVersion = rootProject.file("release/version.txt").readText().trim().split(Regex("\\s+"))
val snapshotNumber = releaseVersion[0].toInt()
android {
    namespace = "ir.rakatcounter.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "ir.rakatcounter.app"
        minSdk = 26
        targetSdk = 35
        versionCode = snapshotNumber + 1
        versionName = releaseVersion[1]
        resValue("string", "snapshot_number", releaseVersion[0])
    }
    buildTypes {
        release { isMinifyEnabled = true; isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    packaging { jniLibs.useLegacyPackaging = true }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.material3:material3")
    implementation("com.google.mlkit:pose-detection-accurate:18.0.0-beta5")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
}
