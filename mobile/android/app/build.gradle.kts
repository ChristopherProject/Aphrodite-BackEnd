plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val site = providers.gradleProperty("aphroditeHost").getOrElse("aphrodite.invalid")
require(site.matches(Regex("""[a-z0-9][a-z0-9.-]{0,251}[a-z0-9]"""))) { "Set a lowercase DNS name without scheme, path or port" }
android {
    namespace = "it.adrian.aphrodite"
    compileSdk = 35
    defaultConfig {
        applicationId = "it.adrian.aphrodite"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "HOST", "\"$site\"")
    }
    sourceSets["main"].assets.srcDir("../../shared")
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
