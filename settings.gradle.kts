pluginManagement {
    includeBuild("build-logic")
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
    }
}

rootProject.name = "CrashReplay"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(":app")

include(":core:model")
include(":core:sensors")
include(":core:reconstruction")
include(":core:storage")

include(":feature:live")
include(":feature:replay")
include(":feature:evidence")
include(":feature:statement")
include(":feature:report")
include(":feature:replay3d")

include(":ai:stt")
include(":ai:llm")

include(":cloud:engine")
