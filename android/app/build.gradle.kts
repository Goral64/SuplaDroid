plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "pl.supladroid"
    compileSdk = 35

    defaultConfig {
        applicationId = "pl.supladroid"
        minSdk = 24
        // The server programs run from the app's data directory, which Android allows only up to 28.
        targetSdk = 28
        versionCode = 1
        versionName = "0.2.0-dev"
        ndk { abiFilters += "arm64-v8a" }
    }

    // The bootstrap (programs built with termux-packages) is not kept in git,
    // scripts/build-apk.sh puts it in build/bootstrap.
    sourceSets["main"].assets.srcDirs(rootProject.file("../build/bootstrap"))
    androidResources { noCompress += "zip" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
