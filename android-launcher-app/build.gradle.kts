// SPDX-License-Identifier: MPL-2.0

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.plugin.compose)
    alias(libs.plugins.kotlin.plugin.serialization)
}

android {
    namespace = "com.jellyscope.launcher"
    compileSdk {
        version =
            release(
                libs.versions.compileSdk
                    .get()
                    .toInt(),
            ) {
                minorApiLevel =
                    libs.versions.compileSdkMinor
                        .get()
                        .toInt()
            }
    }

    defaultConfig {
        applicationId = "com.udnahc.jellyscope.launcher"
        minSdk = 25
        targetSdk =
            libs.versions.targetSdk
                .get()
                .toInt()
        versionCode = 1
        versionName = "0.1.0"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            assets.srcDir(rootProject.file("ui-foundation/src/commonMain/composeResources/files/demo"))
            assets.srcDir(rootProject.file("scripts/android-mpv-bundle"))
            assets.srcDir(
                rootProject.layout.buildDirectory
                    .dir("generated/android-release-license-assets")
                    .get()
                    .asFile,
            )
        }
    }

    packaging.jniLibs.pickFirsts += "**/libc++_shared.so"

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Local verification only; publication/signing is a later release concern.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
        isCoreLibraryDesugaringEnabled = true
    }
}

tasks.named("preBuild").configure {
    dependsOn(rootProject.tasks.named("prepareAndroidReleaseLicenseAssets"))
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    dependsOn(rootProject.tasks.named("verifyAndroidBinaryLicenseMetadataReadiness"))
}

dependencies {
    // Keep the audited mpv libc++ ahead of transitive native runtimes.
    implementation(project(":android-libmpv"))
    implementation(project(":shared-core"))
    implementation(project(":shared-ui"))
    implementation(project(":android-tv-ui"))
    implementation(libs.koin.compose.viewmodel)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.ffmpeg.decoder)
    implementation(project(":ui-focus-scroll"))
    implementation(project(":android-hero-ui"))
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":auth-session"))
    implementation(project(":transport"))
    implementation("org.jetbrains.compose.foundation:foundation:${libs.versions.composeMultiplatform.get()}")
    implementation("org.jetbrains.compose.runtime:runtime:${libs.versions.composeMultiplatform.get()}")
    implementation("org.jetbrains.compose.runtime:runtime-saveable:${libs.versions.composeMultiplatform.get()}")
    implementation("org.jetbrains.compose.ui:ui:${libs.versions.composeMultiplatform.get()}")
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.palette.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.koin.android)
    implementation(libs.jetbrains.lifecycle.runtime.compose)
    implementation(libs.jetbrains.lifecycle.viewmodel.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.ktor3)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.tv.material)
}
