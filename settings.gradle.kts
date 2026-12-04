// DeskShuttle SDK (public mirror). The source of truth lives in the private DeskShuttle repository;
// this repository is refreshed from it with tools/sync-public-sdk.sh on every release.
rootProject.name = "deskshuttle-sdk"

pluginManagement {
    repositories {
        google {
            mavenContent { includeGroupAndSubgroups("androidx"); includeGroupAndSubgroups("com.android"); includeGroupAndSubgroups("com.google") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent { includeGroupAndSubgroups("androidx"); includeGroupAndSubgroups("com.android"); includeGroupAndSubgroups("com.google") }
        }
        mavenCentral()
    }
}

include(":sdk")
