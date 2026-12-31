plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing is injected by CI via environment variables
// (KEYSTORE_PATH / KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD) from
// repository secrets; the keystore itself is never committed. When the
// variables are absent (local dev), release falls back to the debug
// signing config so assembleDebug / local builds keep working.
val keystorePath = System.getenv("KEYSTORE_PATH")
val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
val keyAliasEnv = System.getenv("KEY_ALIAS")
val keyPasswordEnv = System.getenv("KEY_PASSWORD")
val hasReleaseKeystore = !keystorePath.isNullOrBlank() &&
    !keystorePassword.isNullOrBlank() &&
    !keyAliasEnv.isNullOrBlank() &&
    !keyPasswordEnv.isNullOrBlank()

android {
    namespace = "com.even.meowproxy"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.even.meowproxy"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "27.0.1.2-alpha"
        // libbox.aar ships native libraries per ABI; splits below keep
        // each APK to one architecture (x86 32-bit is dropped entirely).
    }

    // Per-ABI APKs so users download only their architecture instead of
    // the ~103 MB universal build. universalApk stays for CI emulator
    // fallback and anyone unsure of their ABI.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildFeatures { compose = true }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            // libbox loads its Go runtime from the extracted .so files;
            // legacy packaging guarantees they exist on disk.
            useLegacyPackaging = true
        }
        resources {
            pickFirsts += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
            )
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties",
            )
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // sing-box Android library (libbox), pinned to sing-box v1.15.0-beta.3.
    // CI builds it from the official upstream source (`make lib_android`)
    // and places it at app/libs/libbox.aar before assembling; it is not
    // vendored in the repository. Java package: io.nekohasekai.libbox.
    implementation(files("libs/libbox.aar"))
}
