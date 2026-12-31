import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.pfongkye.ideas"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "dev.pfongkye.ideas"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // The app targets phones (minSdk 34). arm64 only keeps the LiteRT-LM and Ink natives from doubling the APK (no x86_64 emulator).
        ndk { abiFilters += "arm64-v8a" }
    }

    // Test builds are signed with a stable key when the CI secrets are set, so a new
    // build installs over the previous one and keeps the recordings. Without the
    // secrets, Gradle's default debug key is used, which differs on every CI runner.
    val ciKeystore = System.getenv("IDEAS_KEYSTORE_PATH")?.let { file(it) }?.takeIf { it.exists() }
    if (ciKeystore != null) {
        signingConfigs {
            create("ci") {
                storeFile = ciKeystore
                storePassword = System.getenv("IDEAS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("IDEAS_KEY_ALIAS")
                keyPassword = System.getenv("IDEAS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            if (ciKeystore != null) signingConfig = signingConfigs.getByName("ci")
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // The v1 to v2 migration test builds a v1 database from the exported schema.
                it.systemProperty("roomSchemaDir", "$projectDir/schemas/dev.pfongkye.ideas.data.IdeasDatabase")
                // Screenshot tests only run with -Pscreenshots (they write PNGs into docs/).
                it.systemProperty("screenshots", providers.gradleProperty("screenshots").isPresent.toString())
                it.systemProperty("roborazzi.test.record", providers.gradleProperty("screenshots").isPresent.toString())
                it.systemProperty("screenshotDir", rootProject.file(providers.gradleProperty("screenshotDir").getOrElse("docs/pr-screenshots/m2-cloud-processing")).path)
                if (!providers.gradleProperty("screenshots").isPresent) it.exclude("**/*ScreenshotTest*")
                // Robolectric downloads its Android jar through Maven, so it needs the proxy settings.
                System.getenv("HOME")?.let { home -> it.systemProperty("user.home", home) }
                listOf("https.proxyHost", "https.proxyPort", "http.proxyHost", "http.proxyPort").forEach { key ->
                    System.getProperty(key)?.let { value -> it.systemProperty(key, value) }
                }
            }
        }
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.ink.authoring.compose)
    implementation(libs.androidx.ink.brush)
    implementation(libs.androidx.ink.geometry)
    implementation(libs.androidx.ink.rendering)
    implementation(libs.androidx.ink.storage)
    implementation(libs.androidx.ink.strokes)
    implementation(libs.androidx.webkit)
    implementation(libs.litertlm.android)
    // litertlm-android pulls Fragment 1.1.0 onto the compile classpath (through Play services), which
    // trips the InvalidFragmentVersionForActivityResult lint error. Pin a current version.
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.biometric)
    implementation(libs.play.services.code.scanner)
    implementation(libs.play.services.nearby)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
