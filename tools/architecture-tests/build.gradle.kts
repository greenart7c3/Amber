// Architecture rules the compiler cannot check: which module may import what,
// the Amber.instance ratchet, and the shape of the service/database layers.
// Konsist reads the repository from the file system, so these run under
// `./gradlew test` (or `:architecture-tests:test`) without touching the app's
// test classpath. See docs/architecture.md for the target layering.
plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.gradle.ktlint)
    alias(libs.plugins.detekt)
}

kotlin {
    jvmToolchain(21)
}

tasks.test {
    useJUnit()
    // Konsist reads every module's Kotlin sources directly from disk; track them
    // as task inputs so Gradle caches and skips this task when no Kotlin sources
    // changed, while re-running it whenever any module's source changes.
    inputs.files(
        rootProject.fileTree(".") {
            include("**/src/**/*.kt")
            exclude("**/build/**")
        },
    ).withPropertyName("repoKotlinSources").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    testImplementation(libs.konsist)
    testImplementation(libs.junit)
}
