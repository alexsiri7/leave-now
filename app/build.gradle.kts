plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "net.interstellarai.leavenow"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "net.interstellarai.leavenow"
        minSdk = 31
        targetSdk = 36
        // CI passes the commit count of main; local builds are always 1.
        versionCode = providers.environmentVariable("VERSION_CODE").map(String::toInt).getOrElse(1)
        versionName = "0.1.$versionCode"
    }

    buildTypes {
        // For :device-tests. Its own sources answer in place of TfL.
        create("deviceTest") {
            initWith(getByName("debug"))
        }
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        // MapLibre reads parts of it from wherever they are, which compression would prevent.
        noCompress += "pmtiles"
    }

    lint {
        // MapLibre brings Timber, whose own check would have the app use it too.
        disable += "LogNotTimber"
    }

    sourceSets {
        // The shared pages' texts, icons and font, for notifications and services too, which read Android's own resources.
        getByName("main").res.directories += "../shared/src/commonMain/composeResources"
        for (name in listOf("deviceTest", "test")) getByName(name).kotlin.directories += listOf("src/fakeTfl/java", "src/fakeTflSettings/java")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(projects.shared)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)

    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher.android)
    implementation(libs.datastore.preferences)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.client.okhttp)

    implementation(libs.play.services.location)
    implementation(libs.play.app.update)
    implementation(libs.kotlinx.coroutines.play.services)

    "deviceTestImplementation"(libs.ktor.client.mock)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.kotlinx.coroutines.test)
}

// CI keeps no test report, so its log has to say why a test failed.
tasks.withType<Test>().configureEach {
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
}
