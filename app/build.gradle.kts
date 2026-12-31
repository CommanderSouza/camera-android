import java.net.URI
import java.security.MessageDigest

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

// Translate's library is made of Rust and C++, for one kind of processor at a time: `-Pabi=x86_64` for an emulator.
val processor = (findProperty("abi") ?: "arm64-v8a").toString()

android {
    ndkVersion = "28.0.13004108"
    namespace = "local.camera.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "local.camera.android"
        minSdk = 34
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += processor }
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
    androidResources {
        // LiteRT reads it where it lies
        noCompress += "tflite"
    }
    packaging {
        // OpenCV brings an older one along
        jniLibs.pickFirsts += "**/libc++_shared.so"
        // A smaller download, for a little more room on the phone
        jniLibs.useLegacyPackaging = true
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

/** Models that are part of the app, each from where its makers put it, and checked. */
abstract class Models : DefaultTask() {
    @get:Input
    abstract val wanted: MapProperty<String, String>

    @get:OutputDirectory
    abstract val into: DirectoryProperty

    @TaskAction
    fun fetch() {
        for ((name, from) in wanted.get()) {
            val (address, hash) = from.split(" ")
            val file = into.file("models/$name").get().asFile
            fun right() = file.exists() && MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) } == hash
            if (right()) continue
            file.parentFile.mkdirs()
            URI(address).toURL().openStream().use { input -> file.outputStream().use(input::copyTo) }
            check(right()) { "$address is not the file that was meant" }
        }
    }
}

val models = tasks.register<Models>("models") {
    into = layout.buildDirectory.dir("generated/models")
    val readers = "https://raw.githubusercontent.com/zibo-chen/rust-paddle-ocr/664a945953e46186b37203fa4902a20d60a32809/models"
    wanted = mapOf(
        "page.tflite" to "https://github.com/pynicolas/fairscan-segmentation-model/releases/download/v1.2.0/fairscan-segmentation-model.tflite 96e14d7e610dd0c27b768b228fbc553b4ec119ebe68f3a3594029a25400691d2",
        // Finds text of any language; and reads the Latin letters, so that English is always there
        "detector" to "$readers/PP-OCRv6_tiny_det.mnn 7fab7b858f136bc93a760bdca66aaf25f0ff10accabb31e6ef853a897fb9cfec",
        "latin/reader" to "$readers/PP-OCRv6_tiny_rec.mnn 0a43c3c979a98b905f5e84913209998f510189419b5a5d4152bbb01ce8d17a93",
        "latin/characters" to "$readers/ppocr_keys_v6_tiny.txt c5cbe34ef40c29c4df07ed012bf96569cb69a2d2a01a07027e9f13cb832bd9cd",
    )
}

/** `translate/`, by way of cargo-ndk. */
abstract class Library @Inject constructor(private val run: ExecOperations) : DefaultTask() {
    @get:InputFiles
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val abi: Property<String>

    @get:Internal
    abstract val crate: DirectoryProperty

    @get:Internal
    abstract val ndk: DirectoryProperty

    @get:OutputDirectory
    abstract val into: DirectoryProperty

    @TaskAction
    fun build() {
        val kit = ndk.get().asFile.path
        run.exec {
            workingDir(crate)
            environment("ANDROID_NDK_ROOT", kit)
            environment("ANDROID_NDK_HOME", kit)
            // What the C++ in it is built with
            environment("CMAKE_TOOLCHAIN_FILE", "$kit/build/cmake/android.toolchain.cmake")
            environment("CMAKE_GENERATOR", "Ninja")
            environment("ANDROID_ABI", abi.get())
            environment("ANDROID_PLATFORM", "android-34")
            // One folder for each kind, as CMake keeps what it began with
            commandLine(
                "cargo", "ndk", "build", "--release", "--locked", "--lib", "--target", abi.get(), "--platform", "34", "--link-libcxx-shared",
                "--output-dir", into.get().asFile.path, "--target-dir", crate.get().dir("target/${abi.get()}").asFile.path,
            )
        }
    }
}

val library = tasks.register<Library>("translateLibrary") {
    crate = rootProject.layout.projectDirectory.dir("translate")
    sources.from(rootProject.files("translate/Cargo.toml", "translate/Cargo.lock"), rootProject.fileTree("translate/src"))
    abi = processor
    ndk = androidComponents.sdkComponents.ndkDirectory
    into = layout.buildDirectory.dir("generated/translate")
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(models, Models::into)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(library, Library::into)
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
    // Scan: what FairScan finds, straightens and cleans pages with
    implementation("org.opencv:opencv:4.12.0")
    implementation("com.google.ai.edge.litert:litert:1.4.1")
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
