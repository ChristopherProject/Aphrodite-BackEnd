plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val site = providers.gradleProperty("aphroditeHost").getOrElse("aphrodite.invalid")
require(site.matches(Regex("""[a-z0-9][a-z0-9.-]{0,251}[a-z0-9]"""))) { "Set a lowercase DNS name without scheme, path or port" }
val appVersion = providers.gradleProperty("aphroditeVersion").getOrElse("0.1.0")
val appBuild = providers.gradleProperty("aphroditeBuild").getOrElse("1").toInt()
android {
    namespace = "it.adrian.aphrodite"
    compileSdk = 35
    defaultConfig {
        applicationId = "it.adrian.aphrodite"
        minSdk = 26
        targetSdk = 35
        versionCode = appBuild
        versionName = appVersion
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

// A local Firebase client configuration enables delivery on provisioned builds.
// Unprovisioned CI builds and installations retain the web experience.
if (file("google-services.json").isFile) apply(plugin = "com.google.gms.google-services")
dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.13.0"))
    implementation("com.google.firebase:firebase-messaging")
}
