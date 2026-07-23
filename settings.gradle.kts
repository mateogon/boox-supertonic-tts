// Adapted from k2-fsa/sherpa-onnx android/SherpaOnnxTtsEngine at
// v1.13.4 (142807252687d81b40d6315f23470a1512a00de3).
// SPDX-License-Identifier: Apache-2.0

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "BooxSupertonicTts"
include(":app")
include(":display-test")
