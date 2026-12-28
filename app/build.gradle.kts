plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val sharedDebugKeystorePath = System.getenv("AEGISCOPE_DEBUG_KEYSTORE_PATH")
val sharedDebugStorePassword = System.getenv("AEGISCOPE_DEBUG_STORE_PASSWORD")
val sharedDebugKeyAlias = System.getenv("AEGISCOPE_DEBUG_KEY_ALIAS")
val sharedDebugKeyPassword = System.getenv("AEGISCOPE_DEBUG_KEY_PASSWORD")
val hasSharedDebugSigning = !sharedDebugKeystorePath.isNullOrBlank() &&
    !sharedDebugStorePassword.isNullOrBlank() &&
    !sharedDebugKeyAlias.isNullOrBlank() &&
    !sharedDebugKeyPassword.isNullOrBlank()

android {
    buildFeatures {
        buildConfig = true
    }

    namespace = "com.aegiscope.android"
    compileSdk = 35

    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = "com.aegiscope.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 22
        versionName = "2.1.0-rc1"
    }

    // Firestack embeds a large native library for each ABI. Ship one ABI per APK.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = false
        }
    }

    signingConfigs {
        if (hasSharedDebugSigning) {
            create("sharedDebug") {
                storeFile = file(sharedDebugKeystorePath!!)
                storePassword = sharedDebugStorePassword
                keyAlias = sharedDebugKeyAlias
                keyPassword = sharedDebugKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            // Shared signing identity lets Android install later CI debug APKs as updates.
            if (hasSharedDebugSigning) {
                signingConfig = signingConfigs.getByName("sharedDebug")
            }
        }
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
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.google.android.material:material:1.12.0")
    // Pinned userspace TUN forwarding and connection-monitor engine (MPL-2.0).
    implementation("com.celzero:firestack:d56e399fd5@aar")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
