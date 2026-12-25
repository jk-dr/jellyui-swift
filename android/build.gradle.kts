plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.serialization) apply false
    alias(libs.plugins.chaquopy) apply false
}
// build files can go outside the project (e.g. when it is in a synced folder): set MONARTH_BUILD_DIR
System.getenv("MONARTH_BUILD_DIR")?.let { d -> allprojects { layout.buildDirectory.set(file("$d/${name}")) } }
