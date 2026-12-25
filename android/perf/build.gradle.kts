// The smoothness test: an app that only holds a test. It runs the pretend server (../mock) on the phone itself, opens
// Monarth's "perf" build on it, uses it with a finger and writes down how many pictures came late. See ci/README.md.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.chaquopy)
}
val media = System.getenv("PERF_MEDIA") ?: "$rootDir/mock/media" // what make_media.sh wrote; without it nothing plays
android {
    namespace = "app.monarth.perf"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "app.monarth.perftest"; minSdk = 31; targetSdk = 36; versionCode = 1; versionName = "1"
        ndk { abiFilters += (System.getenv("PERF_ABI") ?: "arm64-v8a").split(",") // (x86_64 for a simulated phone) }
    }
    buildFeatures { buildConfig = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_21; targetCompatibility = JavaVersion.VERSION_21 }
    androidResources { noCompress += listOf("mp3", "m4a", "flac") }
    sourceSets.getByName("main").assets.directories.add(layout.buildDirectory.dir("media").get().asFile.path)
}
chaquopy {
    defaultConfig { version = "3.13" }
    sourceSets.getByName("main") { srcDir("../mock") }
}
val songs by tasks.registering(Copy::class) { from(media) { include("song-*") }; into(layout.buildDirectory.dir("media/media")) }
tasks.named("preBuild") { dependsOn(songs) }
dependencies { implementation(libs.test.runner); implementation(libs.test.junit); implementation(libs.uiautomator); implementation(libs.junit) }
