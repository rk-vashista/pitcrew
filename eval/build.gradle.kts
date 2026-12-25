import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

// The laptop evaluation harness (see eval/README.md). It scores the real routers and the real wake matcher, so the two
// files below are compiled in from where they live: the model-output mapping and the FunctionGemma prompt.
// They only use `core`, but sit in Android modules this plain JVM module cannot depend on.
val sharedSources = layout.buildDirectory.dir("generated/shared")
val copyShared = tasks.register<Sync>("copyShared") {
    from(rootProject.file("driving/src/main/kotlin/dev/pitcrew/driving/router/CommandMapping.kt"))
    from(rootProject.file("runtime-llama/src/main/kotlin/dev/pitcrew/runtime/llama/FunctionGemmaPrompt.kt"))
    into(sharedSources)
}
kotlin.sourceSets.named("main") { kotlin.srcDir(sharedSources) }
tasks.named("compileKotlin") { dependsOn(copyShared) }

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
}

application {
    mainClass.set("dev.pitcrew.eval.MainKt")
}
