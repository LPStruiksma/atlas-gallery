plugins { id("com.android.application") }
// #1162 diagnostic fixture: same package/component as the pinned #1161 recipient
// (9bfa425), no media, provider, permission or network code.
android {
    namespace = "nl.atlas.viewerproof.recipient"
    compileSdk = 36
    defaultConfig {
        applicationId = "nl.atlas.viewerproof.recipient"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "synthetic-observation"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// This standalone diagnostic fixture has no release variant.
androidComponents {
    beforeVariants(selector().withBuildType("release")) { it.enable = false }
}
