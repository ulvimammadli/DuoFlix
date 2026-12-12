plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.blue.dualsub"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.blue.dualsub"
        minSdk = 29
        // Current Android target. USB/internal file access uses "All files access" (MANAGE_EXTERNAL_STORAGE).
        targetSdk = 34
        versionCode = 7
        versionName = "1.6"
    }

    signingConfigs {
        getByName("debug") {
            // fixed key so every CI build can update the installed app in place
            storeFile = file("dualsub-debug.keystore")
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
    lint { abortOnError = false }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
}
