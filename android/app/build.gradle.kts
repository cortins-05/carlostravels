import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Release signing lives outside the repository: android/keystore.properties is ignored by git.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.cortins.carlostravels"
    // 37.1: required by Compose 1.13 and the photo picker's location option.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.cortins.carlostravels"
        minSdk = 29
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"
        // Real phones only; keeps the native map and OCR libraries from multiplying the APK size.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (signing.isNotEmpty()) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release { signingConfig = signingConfigs.findByName("release") }
    }

    buildFeatures { compose = true }

    // The map style and its glyphs are shared with the iOS app and read from where they are.
    sourceSets.getByName("main").assets.srcDir("../../docs/mapa/assets")

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
    }
}

ksp {
    arg("room.generateKotlin", "true")
    // Committed: each released version of the database, to write and test migrations.
    arg("room.schemaLocation", "$projectDir/schemas")
}

tasks.withType<Test>().configureEach {
    // Screenshot tests always write their PNGs; -PshotsDir=... chooses where.
    systemProperty("roborazzi.test.record", "true")
    // Test vectors shared with the iOS app, read in place from the repository.
    val vectors = rootProject.file("../docs/vectores")
    systemProperty("vectorsDir", vectors.absolutePath)
    inputs.dir(vectors).withPropertyName("sharedVectors").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty(
        "shotsDir",
        providers.gradleProperty("shotsDir")
            .getOrElse(layout.buildDirectory.dir("outputs/screenshots").get().asFile.absolutePath),
    )
    systemProperty("schemasDir", file("schemas").absolutePath)
    // The family server built from server/, for the end to end tests; without it they are skipped.
    providers.gradleProperty("carlosServer").orNull?.let { systemProperty("carlosServer", it) }
    maxHeapSize = "2g"
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.photopicker)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.navigation.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.exifinterface)
    implementation(libs.zxing.core)
    implementation(libs.play.code.scanner)
    implementation(libs.maplibre)
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.chinese)
    implementation(libs.okhttp)
    implementation(libs.work.runtime)
    implementation(libs.play.services.auth)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test)
    testImplementation(libs.test.core)
    testImplementation(libs.test.ext.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.work.testing)
}
