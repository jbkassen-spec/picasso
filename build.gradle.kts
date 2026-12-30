// Android modules use the Kotlin support built into the Android Gradle plugin.
// Declaring the Kotlin plugin here fixes the compiler version for every module.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
