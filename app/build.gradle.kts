plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mist.launcher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mist.launcher"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        // Only built for the one device this runs on; cuts every other build to confirm.
        ndk { abiFilters += "arm64-v8a" }
    }

    ndkVersion = "26.1.10909125"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the local debug key so it can be sideloaded directly.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // The Magisk module's files ride inside the APK, so that Mist can install it by itself.
    sourceSets["main"].assets.srcDir("../module/files")
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
}

dependencies {
    // Signatures only; the real classes come from LSPosed at run time.
    compileOnly(files("libs/xposed-stubs.jar"))
    // Hidden framework classes the gesture service extends; the device has the real ones.
    compileOnly(files("libs/framework-stubs.jar"))
    val bom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    // Draws the Steam sign-in QR code.
    implementation("com.google.zxing:core:3.5.3")
}
