plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.mateogon.booxdisplaytest"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.mateogon.booxdisplaytest"
        minSdk = 21
        targetSdk = 34
        versionCode = 10000
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }
}
