// Progetto Finanze: client Android per ezBookkeeping 2.2.0
rootProject.name = "finanze-android"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include(":ezb-api")
