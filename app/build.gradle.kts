plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("androidx.baselineprofile")
    id("io.github.takahirom.roborazzi")
}

baselineProfile {
    // Profile capture is an explicit release-candidate operation, never part of ordinary builds.
    automaticGenerationDuringBuild = false
}

// The Baseline Profile plugin adds a `nonMinifiedRelease` build type that copies
// `release`'s signing config, and `release` is unsigned here (release-signed.yml
// signs it later). Sign only that emulator-installed profiling variant with the
// debug key so the generator can install it; `release` itself is unchanged.
androidComponents {
    finalizeDsl { android ->
        android.buildTypes.findByName("nonMinifiedRelease")?.signingConfig =
            android.signingConfigs.getByName("debug")
    }
}

// A permanent *development* signing identity is optional in CI. Do not put
// any password or keystore in Git history; CI injects these values at build time.
val atlasSigningPath = providers.environmentVariable("ATLAS_STABLE_SIGNING_PATH").orNull
val atlasSigningStorePassword = providers.environmentVariable("ATLAS_STABLE_SIGNING_STORE_PASSWORD").orNull
val atlasSigningKeyAlias = providers.environmentVariable("ATLAS_STABLE_SIGNING_KEY_ALIAS").orNull
val atlasSigningKeyPassword = providers.environmentVariable("ATLAS_STABLE_SIGNING_KEY_PASSWORD").orNull
val atlasSigningParts = listOf(
    atlasSigningPath, atlasSigningStorePassword, atlasSigningKeyAlias, atlasSigningKeyPassword
)
val atlasHasStableSigning = atlasSigningParts.all { !it.isNullOrEmpty() }
val atlasShareProof = providers.gradleProperty("atlasShareProof").orNull == "true"
if (!atlasHasStableSigning && atlasSigningParts.any { !it.isNullOrEmpty() }) {
    throw GradleException("Partial ATLAS signing configuration. Supply all four stable development signing variables or none.")
}

android {
    namespace = "nl.atlas.gallery"
    compileSdk = 36

    defaultConfig {
        applicationId = "nl.atlas.gallery"
        minSdk = 29
        targetSdk = 36
        versionCode = 5
        versionName = "0.3.0-upgrade-candidate"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // ONNX Runtime ships native code for four ABIs. Keep the S24+ (arm64)
        // and the x86_64 API35 test emulator; drop 32-bit ABIs (~90 MB debug).
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    if (atlasHasStableSigning) {
        signingConfigs.create("atlasStableDevelopment") {
            storeFile = file(requireNotNull(atlasSigningPath))
            storePassword = requireNotNull(atlasSigningStorePassword)
            keyAlias = requireNotNull(atlasSigningKeyAlias)
            keyPassword = requireNotNull(atlasSigningKeyPassword)
        }
    }
    buildTypes {
        getByName("debug") {
            if (atlasHasStableSigning) {
                signingConfig = signingConfigs.getByName("atlasStableDevelopment")
            }
        }
        release {
            isMinifyEnabled = false
        }
        // #1124: CI-only, non-distributable share-provider proof build type. It exists
        // only when the proof job passes -PatlasShareProof=true, so ordinary builds,
        // tests and release signing never see it. Same applicationId, provider and
        // store sources as every variant; its only extra source set (src/shareProof)
        // adds the signature-gated proof control. Always the per-job ephemeral debug
        // key, never the stable development identity.
        if (atlasShareProof) {
            if (atlasHasStableSigning) {
                throw GradleException("shareProof refuses the stable development signing identity.")
            }
            create("shareProof") {
                initWith(getByName("debug"))
                signingConfig = signingConfigs.getByName("debug")
                matchingFallbacks += "debug"
            }
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// #1124: Kotlin writes the module name into every class's metadata, so the
// proof build type compiles under the debug module name. Its provider/store
// classes are then byte-for-byte comparable with the debug APK's (the proof
// job compares their full disassembly). Only exists with the explicit opt-in.
if (atlasShareProof) {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        if (name == "compileShareProofKotlin") {
            compilerOptions.moduleName.set("ATLASGallery:app_debug")
        }
    }
}

// #1233: Gradle hides successful JUnit stdout by default. Keep the 250k-row
// before/after writes, bytes and timings in the exact-head CI job log.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    if (name == "testDebugUnitTest") {
        testLogging {
            showStandardStreams = true
        }
        // 5,700 tests in one process took 20 to 28 of the build job's 30 minutes on a runner with four
        // processors, and all of them shared one heap of 512 MB. Now two processes share the classes.
        maxParallelForks = 2
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.04.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.foundation:foundation-layout")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("io.coil-kt.coil3:coil-compose:3.5.0")
    implementation("io.coil-kt.coil3:coil-video:3.5.0")
    implementation("androidx.media3:media3-exoplayer:1.9.4")
    implementation("androidx.media3:media3-ui:1.9.4")
    // Video editor engine (#731, goal #629 M6): same Media3 line as the player above.
    implementation("androidx.media3:media3-transformer:1.9.4")
    implementation("androidx.media3:media3-effect:1.9.4")
    // Native People (#402 wave 2): on-device face detection/embedding runtime (MIT)
    // and resumable, constraint-aware background scanning. No network use.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.2")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    baselineProfile(project(":baselineprofile"))
    testImplementation("junit:junit:4.13.2")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.79.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.79.0")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    // Experimental Apache-2.0 zoom/subsampling spike: Android tests ONLY.
    // The shipped application does not depend on Telephoto or enable it.
    androidTestImplementation("me.saket.telephoto:zoomable-image-coil3:0.19.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
