import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/** What the Android and the iPhone app have in common. Its tests are still in :app. */
kotlin {
    android {
        namespace = "net.interstellarai.leavenow.shared"
        compileSdk = 37
        minSdk = 31
        compilerOptions { jvmTarget = JvmTarget.JVM_17 }
        // For the resources of Compose.
        androidResources.enable = true
    }
    for (iphone in listOf(iosArm64(), iosSimulatorArm64())) {
        iphone.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.datetime)
            api(libs.kotlinx.serialization.json)
            api(libs.ktor.client.core)
            api(libs.lifecycle.viewmodel)
            api(libs.room.common)
            api(libs.compose.multiplatform.runtime)
            api(libs.compose.multiplatform.foundation)
            api(libs.compose.multiplatform.material3)
            api(libs.compose.multiplatform.ui)
            api(libs.compose.multiplatform.resources)
        }
        androidMain.dependencies {
            implementation(libs.activity.compose)
            // The app's tests read what the map was given.
            api(libs.maplibre.android)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}

compose.resources {
    // The app's own screens and tests use them too.
    publicResClass = true
    packageOfResClass = "net.interstellarai.leavenow"
}
