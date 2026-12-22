buildscript {
    // AGP 9 compiles Kotlin itself; this pins the compiler to the version the Compose plugin needs.
    repositories { google(); mavenCentral() }
    dependencies { classpath(libs.kotlin.gradle.plugin) }
}
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
