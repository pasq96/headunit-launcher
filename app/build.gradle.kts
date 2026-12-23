plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Signing: CI/local env vars; without them release falls back to the debug keystore (test signing).
val storePath = System.getenv("KEYSTORE_PATH")?.let { rootProject.file("app").resolve(it).canonicalFile }

composeCompiler {
    // Prefs/AppInfo hold Maps and Drawables the compiler cannot prove immutable: treat them as stable so rows skip recomposition.
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
    // Build time: the APK is sideloaded and nothing collects crash traces, so no Compose mapping file (two extra tasks
    // after R8) and no composition trace markers (profiler only, more code to shrink and run).
    includeComposeMappingFile.set(false)
    includeTraceMarkers.set(false)
}

android {
    namespace = "com.pasq96.headunit"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.pasq96.headunit"
        // PX30/RK3326 head units run Android 10-12 (build.prop API often spoofed): floor 26, target 33.
        minSdk = 26
        targetSdk = 33
        // No native code of our own: filter keeps any transitive .so to the two ABIs these SoCs ship (32/64-bit userland).
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
        // the screenshot workflow runs on an x86_64 emulator; never set for a real build
        System.getenv("EMULATOR_ABI")?.let { ndk.abiFilters += it }
        versionCode = System.getenv("VERSION_CODE")?.toInt() ?: 1
        versionName = System.getenv("VERSION_NAME") ?: "1.0.0"
    }

    signingConfigs {
        if (storePath?.exists() == true) create("release") {
            storeFile = storePath
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources { localeFilters += listOf("it", "en") }
    buildFeatures { compose = true }
    // Play-only and tooling metadata: a sideloaded APK needs neither
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    // Transitive AndroidX .so files ship as-is (the runner has no NDK to strip them): skip the strip step and its warning.
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "DebugProbesKt.bin", "/META-INF/LICENSE*", "/META-INF/NOTICE*", "/META-INF/DEPENDENCIES", "/META-INF/versions/**")
        jniLibs.keepDebugSymbols += "**/*.so"
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.profileinstaller)
}
