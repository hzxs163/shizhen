import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

fun readVersionProps(): Properties {
    val p = Properties()
    val f = rootProject.file("version.properties")
    if (f.exists()) f.inputStream().use { p.load(it) }
    return p
}

val versionProps = readVersionProps()

android {
    namespace = "com.hzxs163.qiuyuantu"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.hzxs163.qiuyuantu"
        minSdk = 26
        targetSdk = 34
        versionCode = versionProps.getProperty("VERSION_CODE", "1").toInt()
        versionName = versionProps.getProperty("VERSION_NAME", "1.0.0")
    }

    signingConfigs {
        create("release") {
            val ksB64 = System.getenv("QY_KEYSTORE_BASE64")
            if (!ksB64.isNullOrBlank()) {
                val ksFile = File(System.getProperty("java.io.tmpdir"), "qiuyuantu-release.keystore")
                ksFile.writeBytes(Base64.getDecoder().decode(ksB64))
                storeFile = ksFile
                storePassword = System.getenv("QY_KEY_STORE_PASSWORD")
                keyAlias = System.getenv("QY_KEY_ALIAS")
                keyPassword = System.getenv("QY_KEY_PASSWORD")
            } else {
                // 本地无密钥时退回 debug 签名，保证 assembleRelease 仍能产出可安装包
                storeFile = File(System.getProperty("user.home"), ".android/debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.github.bumptech.glide:glide:4.16.0")
}
