import java.util.Properties

plugins {
    id("com.android.application")
}

// The PC's Tailscale address and the phone door's key (same as Photo to PC), baked in so the app
// works right after install. Kept in pc.properties next to this folder (not in git).
val pc = Properties().apply { rootProject.file("pc.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "com.david.modularity"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.david.modularity"
        minSdk = 33
        targetSdk = 36
        versionCode = 7
        versionName = "0.7"
        buildConfigField("String", "PC_ADDRESS", "\"${pc.getProperty("address", "")}\"")
        buildConfigField("String", "PC_KEY", "\"${pc.getProperty("key", "")}\"")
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
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-ktx:1.13.0")
}
