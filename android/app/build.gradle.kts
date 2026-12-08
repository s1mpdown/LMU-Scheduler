plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.jett.lmuschedule"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.jett.lmuschedule"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "2.2"
    }

    // SIGNING — update continuity rule: every build Ari installs must be
    // signed with the SAME key, or Android refuses the update. That key
    // is the keystore that signed v1.0 (originally this machine's Android
    // debug keystore; preserved at ~/workspace/tools/signing/). Local
    // builds default to it; CI decodes the identical keystore from the
    // KEYSTORE_BASE64 repo secret and points LMU_KEYSTORE_PATH at it.
    signingConfigs {
        create("releaseKey") {
            storeFile = file(
                System.getenv("LMU_KEYSTORE_PATH")
                    ?: "${System.getProperty("user.home")}/.android/debug.keystore"
            )
            storePassword = System.getenv("LMU_KEYSTORE_PASSWORD") ?: "android"
            keyAlias = System.getenv("LMU_KEY_ALIAS") ?: "androiddebugkey"
            keyPassword = System.getenv("LMU_KEY_PASSWORD") ?: "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("releaseKey")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The build VM is memory-tight; lint-vital on release builds gets
    // the process killed. Sideloaded personal app — skip it.
    lint {
        checkReleaseBuilds = false
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.fragment:fragment-ktx:1.8.3")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
}
