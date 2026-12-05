plugins { id("com.android.application") }
android {
    namespace = "nl.atlas.viewerproof.recipient"
    compileSdk = 36
    defaultConfig {
        applicationId = "nl.atlas.viewerproof.recipient"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "synthetic-proof"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// This standalone proof fixture has no release variant.
androidComponents {
    beforeVariants(selector().withBuildType("release")) { it.enable = false }
}
