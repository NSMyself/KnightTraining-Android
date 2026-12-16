import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    // Open-source licenses, read from every dependency's POM at build time (Profile › About).
    alias(libs.plugins.aboutlibraries)
}

/**
 * Release signing, read from `keystore.properties` at the repo root (gitignored, never committed):
 * storeFile, storePassword, keyAlias, keyPassword. `-PkeystoreProperties=<path>` points elsewhere.
 * Without it, release builds are left unsigned rather than signed with something wrong.
 */
val keystoreProperties = (findProperty("keystoreProperties") as String?)?.let(::file) ?: rootProject.file("keystore.properties")
val releaseSigning: Properties? = if (keystoreProperties.exists()) {
    Properties().also { properties -> keystoreProperties.inputStream().use { properties.load(it) } }
} else {
    null
}

/**
 * Cerberus, the maintainer's backend for diagnostics and coach reports, from `cerberus.apiKey` in
 * `local.properties` (gitignored). Debug builds only, the only ones that report; empty when unset,
 * and the debug menu then says so.
 */
val localProperties: Properties? = rootProject.file("local.properties").takeIf { it.exists() }
    ?.let { file -> Properties().also { properties -> file.inputStream().use { properties.load(it) } } }

val cerberusApiKey: String = localProperties?.getProperty("cerberus.apiKey").orEmpty()

/**
 * The YouTube Data API key (Add Video's durations and playlists), from `youtube.apiKey` in
 * `local.properties` (gitignored), in debug and release alike. Restricted in Google's console to
 * this package and its signing certificates, which the app sends as headers. Empty when unset:
 * Add Video then works as iOS does without a key (single videos from the page, no playlists).
 */
val youTubeApiKey: String = localProperties?.getProperty("youtube.apiKey").orEmpty()

android {
    namespace = "com.knightindustries.knighttraining"
    // Current AndroidX requires compiling against 37; targetSdk (runtime behaviour) stays at 36.
    compileSdk = 37

    defaultConfig {
        // What Play and the phone know the app by; permanent once published. The Kotlin package
        // (`namespace`) is internal and stays as it was.
        applicationId = "eu.numerosinusitados.knighttraining"
        minSdk = 28
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "YOUTUBE_API_KEY", "\"$youTubeApiKey\"")
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = keystoreProperties.parentFile.resolve(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "CERBERUS_API_KEY", "\"$cerberusApiKey\"")
        }
        release {
            buildConfigField("String", "CERBERUS_API_KEY", "\"\"")
            signingConfig = signingConfigs.findByName("release")
            // Native symbols for the libraries' native code (the bundled SQLite, ML Kit), packed
            // into the bundle so Play can read crashes inside them. Needs the NDK installed.
            ndk { debugSymbolLevel = "FULL" }
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.browser)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.reorderable)
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.play.review)
    implementation(libs.aboutlibraries.core)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.glance.appwidget.testing)
    debugImplementation(libs.compose.ui.test.manifest)
}
