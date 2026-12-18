pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google\\.android.*")
                includeGroupByRegex("androidx.*")
            }
        }
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

// Quartz (2.19+) and the libraries it depends on are released on Nostr + Blossom
// instead of Maven Central. Magpie serves them as a Maven repository, trusting
// only the release key releases@vitorpamplona.com names, pinned in gradle/magpie.lock.
// CI (CI=true on GitHub runners) only uses what the committed lock pins; locally the
// lock grows when a version is bumped. -Pmagpie.frozenLock=true|false overrides both.
plugins {
    id("com.vitorpamplona.magpie") version "0.2.3"
}

magpie {
    frozenLock.set(
        providers.gradleProperty("magpie.frozenLock")
            .orElse(providers.environmentVariable("CI"))
            .map { it.toBoolean() }
            .orElse(false),
    )
    group("com.vitorpamplona.crypto")
    group("com.vitorpamplona.schnorr256k1")
    group("com.vitorpamplona.negentropy")
    group("com.vitorpamplona.quartz")
}

// Repository mode and central repositories are still @Incubating in Gradle.
@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google\\.android.*")
                includeGroupByRegex("androidx.*")
            }
        }
        if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        }
        mavenCentral()
    }
}
rootProject.name = "Nostr Signer"
include(":app")
include(":cli")
include(":common")
include(":commonsui")
include(":desktop")
include(":unused-code")
project(":unused-code").projectDir = file("tools/unused-code")
include(":architecture-tests")
project(":architecture-tests").projectDir = file("tools/architecture-tests")
include(":detekt-rules")
project(":detekt-rules").projectDir = file("tools/detekt-rules")
include(":fuzz-tests")
project(":fuzz-tests").projectDir = file("tools/fuzz-tests")
