plugins {
    alias(libs.plugins.android.test)
}

android {
    namespace = "net.interstellarai.leavenow.devicetest"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 31
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
    // The tests kill the app, so they must not run inside its process.
    experimentalProperties["android.experimental.self-instrumenting"] = true

    buildTypes {
        create("deviceTest") {
            initWith(getByName("debug"))
        }
    }

    // For a database as an earlier version of the app left it.
    sourceSets["main"].assets.srcDir("../app/schemas")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    beforeVariants { it.enable = it.buildType == "deviceTest" }
}

dependencies {
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
}
