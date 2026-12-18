import org.gradle.api.artifacts.repositories.MavenArtifactRepository
import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import java.io.File
import java.security.MessageDigest

val m2Dir = File(System.getenv("AMBER_NIX_M2") ?: error("AMBER_NIX_M2 is not set"))

beforeSettings {
    pluginManagement.repositories.maven {
        name = "AmberNixLocal"
        url = m2Dir.toURI()
        metadataSources {
            gradleMetadata()
            mavenPom()
            artifact()
        }
    }
}

settingsEvaluated {
    dependencyResolutionManagement.repositories.removeIf { repo ->
        repo is MavenArtifactRepository && repo.url.scheme != "file"
    }
    dependencyResolutionManagement.repositories.maven {
        name = "AmberNixLocal"
        url = m2Dir.toURI()
        metadataSources {
            gradleMetadata()
            mavenPom()
            artifact()
        }
    }
}

allprojects {
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }

    afterEvaluate {
        if (path == ":desktop") {
            tasks.register<Copy>("nixStageDesktop") {
                dependsOn("jar", "skikoNatives")
                val skikoPattern = Regex("^skiko-awt-runtime-(.+?)-[0-9.]+\\.jar$")
                from(tasks.named("jar")) { into("lib") }
                from(
                    configurations.named("runtimeClasspath").map { cp ->
                        cp.filter { !skikoPattern.matches(it.name) }
                    },
                ) {
                    into("lib")
                    eachFile {
                        val sha = MessageDigest.getInstance("SHA-256")
                            .digest(file.readBytes())
                            .take(8)
                            .joinToString("") { "%02x".format(it) }
                        name = "${name.removeSuffix(".jar")}-$sha.jar"
                    }
                }
                from(layout.buildDirectory.dir("skiko-natives")) { into("skiko") }
                into(layout.buildDirectory.dir("nix-desktop"))
            }
        }
    }
}
