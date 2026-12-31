import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val keystorePropsFile = rootProject.file("keystore/keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

val resolvedVersionCode = (project.findProperty("appVersionCode")?.toString()?.toIntOrNull()) ?: 4
val resolvedVersionName = (project.findProperty("appVersionName")?.toString()?.takeIf { it.isNotBlank() }) ?: "0.4.0"

android {
    namespace = "au.phev.copilot"
    compileSdk = 35

    defaultConfig {
        applicationId = "au.phev.copilot"
        minSdk = 26
        targetSdk = 35
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "API_BASE_URL", "\"https://au-phev-copilot-worker.pcdogr.workers.dev/\"")
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")
                ?: keystoreProps.getProperty("storeFile")
            if (!ksPath.isNullOrBlank()) {
                val f = file(ksPath)
                if (f.exists()) {
                    storeFile = f
                    storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                        ?: keystoreProps.getProperty("storePassword")
                    keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                        ?: keystoreProps.getProperty("keyAlias")
                    keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
                        ?: keystoreProps.getProperty("keyPassword")
                }
            }
        }
    }

    buildTypes {
        val releaseSigning = signingConfigs.getByName("release")
        val hasReleaseKey = releaseSigning.storeFile?.exists() == true

        debug {
            if (hasReleaseKey) {
                signingConfig = releaseSigning
            }
        }
        release {
            if (hasReleaseKey) {
                signingConfig = releaseSigning
            }
            isMinifyEnabled = false
            isShrinkResources = false
            ndk {
                // 99.9% modern Android 8+ physical phones in AU are arm64-v8a; cuts APK size from ~59MB to ~28MB
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)

    implementation(libs.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.retrofit.core)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp.logging)

    implementation(libs.play.services.location)
    implementation(libs.maplibre.android)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
