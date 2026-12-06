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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // morphe-patcher for in-app patching; needs gpr.user/gpr.key (classic PAT, read:packages) in ~/.gradle/gradle.properties.
        maven("https://maven.pkg.github.com/MorpheApp/registry") {
            credentials {
                username = providers.gradleProperty("gpr.user").orNull
                password = providers.gradleProperty("gpr.key").orNull
            }
            content { includeGroup("app.morphe") }
        }
        // morphe-patcher's ARSCLib and smali forks.
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\.MorpheApp.*") } }
    }
}

rootProject.name = "NmaxConnect"
include(":app")
include(":osmand-shaded")
project(":osmand-shaded").projectDir = file("app/osmand-shaded")
