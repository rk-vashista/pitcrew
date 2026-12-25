import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/** Copies the repository's THIRD_PARTY_NOTICES.md into the app's assets, so the Licences screen shows the real file. */
abstract class CopyNotices : DefaultTask() {
    @get:InputFile
    abstract val notices: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = outputDir.get().asFile
        target.mkdirs()
        notices.get().asFile.copyTo(File(target, "THIRD_PARTY_NOTICES.md"), overwrite = true)
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.pitcrew.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "dev.pitcrew.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.0-beta.2"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Packaging settings that a library cannot apply to the final APK.
    packaging {
        jniLibs {
            // ggml discovers its CPU backend variants (libggml-cpu-android_*.so) by scanning
            // nativeLibraryDir, so the libraries must be extracted to disk at install time.
            useLegacyPackaging = true
            // Unused C and C++ API wrappers inside the sherpa-onnx AAR (about 8 MB).
            excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // Preview screenshots are written only when PITCREW_SHOTS names an output directory.
                val shots = System.getenv("PITCREW_SHOTS").orEmpty()
                test.maxHeapSize = "2g"
                test.inputs.property("previewShotsDir", shots)
                if (shots.isNotEmpty()) test.systemProperty("roborazzi.test.record", "true")
            }
        }
    }

    androidResources {
        // piper-phonemize bundles espeak-ng-data as assets, but each voice ships its own copy.
        // The first entry drops it; the rest is the AGP default ignore list.
        ignoreAssetsPattern = "!espeak-ng-data:!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
}

val copyNotices = tasks.register<CopyNotices>("copyNotices") {
    notices.set(rootProject.layout.projectDirectory.file("THIRD_PARTY_NOTICES.md"))
    outputDir.set(layout.buildDirectory.dir("generated/notices"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyNotices, CopyNotices::outputDir)
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":models"))
    implementation(project(":runtime-sherpa"))
    implementation(project(":runtime-llama"))
    implementation(project(":driving"))
    implementation(project(":tools"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // Preview screenshots on the JVM (see PreviewScreenshotTest). Test-only: nothing here ships in the APK.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.preview.scanner)
    testImplementation(libs.composable.preview.scanner)
}
