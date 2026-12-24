plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    buildFeatures {
        buildConfig = true
    }

    namespace = "com.aegiscope.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aegiscope.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "2.0"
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
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.google.android.material:material:1.12.0")
    // Pinned userspace TUN forwarding and connection-monitor engine (MPL-2.0).
    implementation("com.celzero:firestack:d56e399fd5@aar")
    testImplementation("junit:junit:4.13.2")
}
