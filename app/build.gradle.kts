import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version numbers come from CI so every push is a newer, installable update.
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.jondude1.birdnetgo"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jondude1.birdnetgo"
        minSdk = 26
        targetSdk = 35
        versionCode = runNumber
        versionName = "1.0.$runNumber"
        // LiteRT native libraries: every phone and tablet in use is arm64.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // One permanent key from build #1, committed on purpose: this is a sideloaded app,
    // and Android refuses to update an app that was signed with a different key.
    signingConfigs {
        create("birdnetgo") {
            storeFile = rootProject.file("keystore/birdnetgo.jks")
            storePassword = "birdnetgo"
            keyAlias = "birdnetgo"
            keyPassword = "birdnetgo"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("birdnetgo")
            isMinifyEnabled = false
        }
        debug {
            signingConfig = signingConfigs.getByName("birdnetgo")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The TFLite models are memory-mapped straight out of the APK.
    androidResources {
        noCompress += listOf("tflite")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // On-device BirdNET inference (Google LiteRT = the successor of TensorFlow Lite)
    implementation("com.google.ai.edge.litert:litert:1.4.2")

    // RTSP client + audio decoding for the camera streams (video is never requested)
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.11.1")

    // Embedded web server for the dashboard and the BirdNET-Go style API
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
