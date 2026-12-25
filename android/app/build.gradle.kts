plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The commit this APK is built from. The core in jniLibs comes from the same
// commit (CI, plan A3), so the app can compare it with `libspdhost.so caps`
// build_sha. Outside git (or with git missing) it is "unknown".
val gitSha: String = runCatching {
    providers.exec {
        commandLine("git", "rev-parse", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
}.getOrDefault("").let { if (Regex("[0-9a-f]{40}").matches(it)) it else "unknown" }

val spdhostVersionName: String =
    (findProperty("spdhostVersionName") as? String)?.takeIf { it.isNotBlank() } ?: "1.0.0"
val spdhostVersionCode: Int =
    (findProperty("spdhostVersionCode") as? String)?.toIntOrNull() ?: 10000

android {
    namespace = "io.github.seuj09.spdhost"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "io.github.seuj09.spdhost"
        minSdk = 24
        targetSdk = 35
        versionCode = spdhostVersionCode
        versionName = spdhostVersionName
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
        ndk {
            // The two ABIs `make cross` builds (plan §3, §7). No x86: the
            // static core exists only for ARM.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    val keystoreFile = System.getenv("ANDROID_KEYSTORE_PATH")
        ?.takeIf { it.isNotBlank() }
        ?.let { file(it) }
        ?.takeIf { it.isFile }

    if (keystoreFile != null) {
        signingConfigs {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (keystoreFile != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    packaging {
        jniLibs {
            // libspdhost.so is a static executable, not a JNI library. It must
            // be extracted to nativeLibraryDir (extractNativeLibs=true) so it
            // can be exec'd from there; it is never exec'd from filesDir.
            useLegacyPackaging = true
            // Ship the exact `make cross` bytes (same sha256 as the zips):
            // never let AGP strip it.
            keepDebugSymbols += "**/libspdhost.so"
        }
    }

    dependenciesInfo {
        // Omit Google's encrypted DependencyInfoBlock so release APKs are reproducible
        // and compliant with F-Droid / IzzyOnDroid inclusion policies.
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // E8: Robolectric needs the merged manifest and resources.
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Tests read src/main files (manifest, device_filter.xml,
            // sources) relative to the module dir.
            it.workingDir = projectDir
            // Use Google's Maven Central GCS mirror by default so Robolectric's
            // MavenArtifactFetcher does not flake on repo1.maven.org rate limits.
            it.systemProperty(
                "robolectric.dependency.repo.url",
                System.getProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2",
                ),
            )
            it.systemProperty(
                "robolectric.dependency.repo.id",
                System.getProperty("robolectric.dependency.repo.id", "maven-central-gcs"),
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.hiddenapibypass)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
