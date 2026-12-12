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
        // GeckoView (flavor gecko saja) diterbitkan Mozilla di sini.
        maven {
            url = uri("https://maven.mozilla.org/maven2")
        }
    }
}
rootProject.name = "WebClone"
include(":app")
