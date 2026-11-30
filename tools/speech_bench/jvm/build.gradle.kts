plugins {
    kotlin("jvm") version "2.4.10"
    application
}
kotlin {
    jvmToolchain(17)
    sourceSets.main {
        kotlin.srcDir("../../../app/src/main/java/nl/atlas/gallery/featurespeech")
    }
}
dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime:1.23.2")
    implementation("org.json:json:20250517")
}
application {
    mainClass.set("nl.atlas.gallery.featurespeech.Speech1HostKt")
}
