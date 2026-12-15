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
        // VERSION is the release number, e.g. 0.2.1 gives versionCode 201.
        versionName = rootProject.file("../VERSION").readText().trim()
        versionCode = versionName!!.split(".").map { it.toInt() }.let { (a, b, c) -> a * 10000 + b * 100 + c }
        ndk { abiFilters += "arm64-v8a" }
    }

    // Release builds are signed in CI; the key comes from the environment, never from the repo.
    val keystore = System.getenv("SDR_KEYSTORE")
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("SDR_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("SDR_KEY_ALIAS")
            keyPassword = System.getenv("SDR_KEY_PASSWORD")
        }
        buildTypes["release"].signingConfig = signingConfigs["release"]
    }

    // The bootstrap (programs built with termux-packages) is not kept in git,
    // scripts/build-apk.sh puts it in build/bootstrap.
    sourceSets["main"].assets.srcDirs(rootProject.file("../build/bootstrap"))
    androidResources { noCompress += "zip" }

    // Not for Google Play, which wants a newer target; see targetSdk above.
    lint { disable += "ExpiredTargetSdkVersion" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
