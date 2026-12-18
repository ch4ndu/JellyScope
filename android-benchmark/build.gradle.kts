// SPDX-License-Identifier: MPL-2.0

plugins {
    alias(libs.plugins.android.test)
}

val host = providers.gradleProperty("jellyscopeBenchmark").get()
val applicationId = if (host == "launcher") "com.udnahc.jellyscope.launcher" else "com.udnahc.jellyscope"
val benchmarkTarget = "$applicationId.benchmark.$host"

android {
    namespace = "com.jellyscope.benchmark"
    targetProjectPath = rootProject.extra["benchmarkProjectPath"] as String
    experimentalProperties["android.experimental.self-instrumenting"] = true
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
        minSdk = 29
        targetSdk =
            libs.versions.targetSdk
                .get()
                .toInt()
        testApplicationId = "$benchmarkTarget.test"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["benchmarkTarget"] = benchmarkTarget
    }

    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

androidComponents {
    beforeVariants { it.enable = it.buildType == "benchmark" }
}

dependencies {
    implementation(libs.androidx.macrobenchmark)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.junit)
}
