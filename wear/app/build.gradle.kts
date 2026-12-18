import java.io.File

plugins { id("com.android.application") }

val root = rootDir.parentFile   // ~/BlockHeightBuild
val passFile = File(root, "release-key.password")
val keyPass = if (passFile.exists()) passFile.readText().trim() else null

android {
    namespace = "app.blockheight.wear"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.blockheight"
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    // Signing key is not in the repo. Without it the release build comes out unsigned.
    if (keyPass != null) signingConfigs {
        create("release") {
            storeFile = File(root, "release-key.jks")
            storePassword = keyPass
            keyAlias = "blockheight"
            keyPassword = keyPass
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (keyPass != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.wear.watchface:watchface-complications-data-source:1.2.1")
}
