// Optional: Android Studio / Gradle build. The APK shipped was built with ../build.sh (no Gradle).
plugins {
    id("com.android.application")
}

android {
    namespace = "app.blockheight"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.blockheight"
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        versionName = "1.3"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation("info.guardianproject:tor-android:0.4.9.13")
    implementation("info.guardianproject:jtorctl:0.4.5.7")
    implementation("androidx.localbroadcastmanager:localbroadcastmanager:1.1.0")
}
