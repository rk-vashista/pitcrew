pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            // Serves the prebuilt sherpa-onnx and piper-phonemize AARs (see gradle/verification-metadata.xml).
            content {
                includeGroup("com.github.k2-fsa.sherpa-onnx")
                includeGroup("com.github.csukuangfj.piper-phonemize")
            }
        }
    }
}

rootProject.name = "pitcrew"

include(":core")
include(":models")
include(":app")
include(":runtime-sherpa")
include(":runtime-llama")
include(":driving")
include(":tools")
include(":eval")
