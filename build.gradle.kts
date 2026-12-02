plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.locationlab"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.locationlab"
        minSdk = 24
        targetSdk = 34
        versionCode = 4
        versionName = "4.0"
    }
    // مفتاح توقيع ثابت: يسمح بتثبيت كل نسخة جديدة فوق القديمة دون حذف بياناتك
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
}
