plugins {
    id("com.android.application")
}

// The version is in android/VERSION. CI passes -PversionCode=<build number>;
// local builds are build 1 ("dev"), which the update check treats as older
// than any published build.
val appVersionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1
val appVersion = rootProject.file("VERSION").readText().trim()
val appVersionName = appVersion + if (hasProperty("versionCode")) " (build $appVersionCode)" else " (dev)"

// Release signing comes from the environment (set by CI from repository
// secrets). Without it, release builds fall back to the debug key.
val keystorePath: String? = System.getenv("ANDROID_KEYSTORE_PATH")

android {
    namespace = "dev.vermilion10.belfastserver"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.vermilion10.belfastserver"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName

        // Repository whose releases the app checks for updates.
        buildConfigField("String", "UPDATE_REPO", "\"vermilion10/belfast\"")
        buildConfigField("String", "RELEASE_TAG_PREFIX", "\"android-v\"")

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            // The server binary is run as a process, so it must be extracted
            // to nativeLibraryDir instead of being loaded from the APK.
            useLegacyPackaging = true
        }
    }

    androidResources {
        // data.zip is already compressed.
        noCompress += "zip"
    }
}
