plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.chunseongjun.crumbleoverlay"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.chunseongjun.crumbleoverlay"
        minSdk = 26
        targetSdk = 34
        versionCode = 12
        versionName = "7.6"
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
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    // 한국어 + 라틴 문자/숫자를 함께 읽는 온디바이스 OCR (모델 내장, Play 서비스 다운로드 불필요)
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
}
