plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dias.vtreaction"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dias.vtreaction"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "1.0-OneUI9.5"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    compileOnly("de.robv.android.xposed:api:82")
}
