import com.android.build.api.artifact.SingleArtifact
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.w3c.dom.Element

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

/**
 * Checks the merged manifests of both variants, after every library has been merged in:
 * - every exported component that only the debug build has requires android.permission.DUMP;
 * - nothing declared in a debug source set reaches the release manifest;
 * - in release, every exported component other than the launcher activity requires a permission.
 */
abstract class CheckExportedComponents : DefaultTask() {
    @get:InputFile
    abstract val debugManifest: RegularFileProperty

    @get:InputFile
    abstract val releaseManifest: RegularFileProperty

    @get:InputFiles
    abstract val debugSourceManifests: ConfigurableFileCollection

    private class Component(val name: String, val exported: Boolean, val permission: String)

    private fun components(file: File): List<Component> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(file)
        val android = "http://schemas.android.com/apk/res/android"
        return listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { tag ->
            val nodes = document.getElementsByTagName(tag)
            (0 until nodes.length).map { i ->
                val element = nodes.item(i) as Element
                Component(
                    element.getAttributeNS(android, "name"),
                    element.getAttributeNS(android, "exported") == "true",
                    element.getAttributeNS(android, "permission"),
                )
            }
        }
    }

    @TaskAction
    fun check() {
        val debug = components(debugManifest.get().asFile)
        val release = components(releaseManifest.get().asFile)
        val releaseNames = release.map { it.name }.toSet()
        val declaredForDebug = debugSourceManifests.files.flatMap { components(it) }.map { it.name }.toSet()
        val debugOnly = debug.filter { it.name !in releaseNames }

        val problems = mutableListOf<String>()
        if (declaredForDebug.isEmpty() || debugOnly.isEmpty()) problems += "found no debug components, so nothing was checked"
        debugOnly.filter { it.exported && it.permission != "android.permission.DUMP" }
            .forEach { problems += "debug: ${it.name} is exported without android.permission.DUMP" }
        release.filter { it.name in declaredForDebug || ".debug." in it.name }
            .forEach { problems += "release: contains the debug component ${it.name}" }
        release.filter { it.exported && it.permission.isEmpty() && it.name != "dev.pitcrew.app.MainActivity" }
            .forEach { problems += "release: ${it.name} is exported without a permission" }
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The release key stays outside the repository. Where its properties file is, first match wins: the Gradle property
// pitcrew.signingProperties, the environment variable PITCREW_SIGNING_PROPERTIES, ~/.config/pitcrew/signing.properties.
// The file holds storeFile (absolute, or relative to the file), storePassword, keyAlias and keyPassword. Without the
// file the release build succeeds and its APK is unsigned.
val signingPropertiesFile = file(
    providers.gradleProperty("pitcrew.signingProperties")
        .orElse(providers.environmentVariable("PITCREW_SIGNING_PROPERTIES"))
        .getOrElse("${System.getProperty("user.home")}/.config/pitcrew/signing.properties"),
)
val signingProperties = providers.fileContents(layout.file(providers.provider { signingPropertiesFile })).asText.orNull
    ?.let { text -> Properties().apply { load(text.reader()) } }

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
        versionCode = 3
        versionName = "0.1.0-beta.3"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    val releaseSigning = signingProperties?.let { properties ->
        fun required(key: String) = requireNotNull(properties.getProperty(key)?.takeIf { it.isNotEmpty() }) {
            "The release signing properties file has no $key"
        }
        signingConfigs.create("release") {
            storeFile = signingPropertiesFile.parentFile.resolve(required("storeFile"))
            storePassword = required("storePassword")
            keyAlias = required("keyAlias")
            keyPassword = required("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = releaseSigning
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

val checkExportedComponents = tasks.register<CheckExportedComponents>("checkExportedComponents") {
    group = "verification"
    description = "Checks which components the debug and release manifests export."
    debugSourceManifests.from(
        rootProject.layout.projectDirectory.asFileTree.matching { include("*/src/debug/AndroidManifest.xml") },
    )
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyNotices, CopyNotices::outputDir)
        val manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        when (variant.name) {
            "debug" -> checkExportedComponents.configure { debugManifest.set(manifest) }
            "release" -> checkExportedComponents.configure { releaseManifest.set(manifest) }
        }
    }
}

tasks.matching { it.name == "test" || it.name == "check" }.configureEach { dependsOn(checkExportedComponents) }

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
