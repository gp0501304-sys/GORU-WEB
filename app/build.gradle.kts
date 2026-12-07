plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.whitetabs"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.whitetabs"
        minSdk = 24
        targetSdk = 34
        versionCode = 10
        versionName = "3.4"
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
    implementation("androidx.webkit:webkit:1.17.1")
}
