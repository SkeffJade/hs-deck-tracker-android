plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// In GitHub Actions gezet: oplopend versienummer en de vaste ondertekensleutel.
val versieCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
val sleutelBestand = System.getenv("KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "nl.hsoverlay"
    compileSdk = 35

    defaultConfig {
        applicationId = "nl.hsoverlay"
        minSdk = 26
        targetSdk = 35
        versionCode = versieCode
        versionName = "1.0.$versieCode"
    }

    signingConfigs {
        if (sleutelBestand != null) {
            create("vast") {
                storeFile = sleutelBestand
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Releases: vaste sleutel (nodig voor automatische updates).
            // Lokaal of zonder sleutel: de debug-sleutel, zodat de APK toch te installeren is.
            signingConfig = signingConfigs.findByName("vast") ?: signingConfigs.getByName("debug")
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
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}
