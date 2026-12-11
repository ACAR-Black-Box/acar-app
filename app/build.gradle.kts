plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release builds receive the tag through -Pacar.versionTag=vX.Y.Z; a malformed tag fails here.
val appVersion = providers.gradleProperty("acar.versionTag").orNull
    ?.let(AppVersion::fromTag)
    ?: AppVersion.DEVELOPMENT

// Signing material comes from the environment (CI secrets), never from the repository.
val releaseKeystore = providers.environmentVariable("ACAR_KEYSTORE_PATH").orNull

android {
    namespace = "io.github.acar_black_box.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // Final from the first release on: see docs/adr/0001-discretion-sans-dissimulation.md.
        applicationId = "io.github.acar_black_box.app"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersion.code
        versionName = appVersion.name
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("ACAR_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ACAR_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ACAR_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    dependenciesInfo {
        // Google-encrypted dependency metadata is unreadable for F-Droid; nothing to gain here.
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.work.runtime)
    implementation(libs.media3.container)
    implementation(libs.media3.muxer)
    implementation(libs.tink.android)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(project(":recording-format"))
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.media3.extractor)
    testImplementation(libs.okhttp.mockwebserver)
}

// Robolectric needs Java 21 to emulate Android 17 (API 37); the app itself still targets Java 17.
tasks.withType<Test>().configureEach {
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
}

val verifyNoGoogleServices by tasks.registering(VerifyNoGoogleServices::class) {
    group = "verification"
    description = "Fails if Google Play Services or Firebase is among the app's dependencies."
    listOf("debugRuntimeClasspath", "releaseRuntimeClasspath").forEach { name ->
        dependencyGraphs.add(configurations.named(name).flatMap { it.incoming.resolutionResult.rootComponent })
    }
}

tasks.named("check") { dependsOn(verifyNoGoogleServices) }
