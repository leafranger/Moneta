// Progetto Finanze: client Android per ezBookkeeping 2.2.0
rootProject.name = "finanze-android"

pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":ezb-api")
include(":app")
