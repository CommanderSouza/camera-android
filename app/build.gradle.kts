plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

// The release key lives outside the repo and the cloud: ~/.secrets/camera-android.jks, its
// password in camera-android.pass. Without them, release builds come out unsigned.
val secrets = File(System.getProperty("user.home"), ".secrets")
val releaseKey = File(secrets, "camera-android.jks")
val releasePassword = File(secrets, "camera-android.pass")

android {
    namespace = "local.camera.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "local.camera.android"
        minSdk = 34
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 1
        versionName = "0.1.0"
    }
    signingConfigs {
        if (releaseKey.exists() && releasePassword.exists()) {
            create("release") {
                storeFile = releaseKey
                storePassword = releasePassword.readText().trim()
                keyAlias = "camera"
                keyPassword = storePassword
            }
        }
    }
    buildTypes {
        debug {
            // Installs beside the release, never over it.
            applicationIdSuffix = ".debug"
            // `-Pbuild=test4`, so that a report says which build it is from
            versionNameSuffix = "-" + (findProperty("build") ?: "debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests {
            // Robolectric draws the screenshot tests with the app's own resources.
            isIncludeAndroidResources = true
            all {
                it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
                it.maxHeapSize = "2g"
            }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    val camerax = "1.7.0"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-compose:$camerax")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    testImplementation(kotlin("test-junit"))
    // Screenshot tests of the main screens (src/test/screenshots), drawn on the JVM.
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.83.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.83.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("com.google.android.material:material:1.14.0")
    // What only a real Android can tell: its media store and its files (src/androidTest).
    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
