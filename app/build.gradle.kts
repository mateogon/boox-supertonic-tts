// Android baseline adapted from k2-fsa/sherpa-onnx SherpaOnnxTtsEngine
// v1.13.4 (142807252687d81b40d6315f23470a1512a00de3).
// SPDX-License-Identifier: Apache-2.0

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.learningledger.readingtts"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.learningledger.readingtts"
        minSdk = 21
        targetSdk = 34
        versionCode = 10000
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    sourceSets {
        getByName("main") {
            // A2 owns creation and verification of this cache. Keeping it outside app/
            // avoids committing large upstream binaries while preserving a stable build contract.
            jniLibs.srcDir("../vendor-cache/bootstrap/jniLibs")
            assets.srcDir("../vendor-cache/bootstrap/assets")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
}
