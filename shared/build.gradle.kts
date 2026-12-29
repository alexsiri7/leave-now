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
            implementation(libs.compose.multiplatform.runtime)
        }
        iosMain.dependencies {
            implementation(libs.compose.multiplatform.foundation)
            implementation(libs.compose.multiplatform.material3)
            implementation(libs.compose.multiplatform.ui)
            implementation(libs.ktor.client.darwin)
        }
    }
}
