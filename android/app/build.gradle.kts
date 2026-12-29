import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.serialization)
}

// the signing key stays on the owner's Mac; without it (GitHub, other people) release builds are signed with the debug key
val signing = Properties().apply {
    val f = file(System.getenv("MONARTH_SIGNING") ?: "${System.getProperty("user.home")}/Library/Android/monarth-key/signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    testOptions { unitTests.isReturnDefaultValues = true } // (the log)
    namespace = "app.monarth.android"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "app.monarth.android"
        minSdk = 31
        targetSdk = 36
        versionCode = 23
        versionName = "1.0.0"
        // which version of the code this is (the log says it: the version's number stays the same)
        buildConfigField("String", "COMMIT", "\"${runCatching { providers.exec { commandLine("git", "rev-parse", "--short=8", "HEAD") }.standardOutput.asText.get().trim() }.getOrDefault("")}\"")
        buildConfigField("boolean", "DOORS", "false") // the tests' own ways in (Tour)
    }
    signingConfigs {
        if (signing.containsKey("storeFile")) create("own") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug"; buildConfigField("boolean", "DOORS", "true") }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("own") ?: signingConfigs.getByName("debug")
        }
        // the app as people get it, but one the smoothness test (:perf) can open on a screen and sign in
        create("perf") {
            initWith(getByName("release"))
            applicationIdSuffix = ".perf"
            buildConfigField("boolean", "DOORS", "true")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_21; targetCompatibility = JavaVersion.VERSION_21 }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui); implementation(libs.compose.foundation); implementation(libs.compose.material3)
    implementation(libs.activity.compose); implementation(libs.core.ktx)
    implementation(libs.lifecycle.compose); implementation(libs.lifecycle.process)
    implementation(libs.window); implementation(libs.work); implementation(libs.glance)
    implementation(libs.mediarouter); implementation(libs.cast)
    implementation(libs.media3.exoplayer); implementation(libs.media3.hls); implementation(libs.media3.session)
    implementation(libs.media3.ui); implementation(libs.media3.cast); implementation(libs.media3.okhttp)
    implementation(libs.serialization); implementation(libs.coroutines); implementation(libs.okhttp)
    implementation(libs.coil); implementation(libs.coil.okhttp); implementation(libs.coil.svg); implementation(libs.haze); implementation(libs.haze.glass); implementation(libs.haze.blur)
    implementation(libs.zxing) // (reads QR codes; the camera is Android's own)
    testImplementation(libs.junit)
}
