// What the Android app (:app) and the desktop app (:desktop) show, from one
// source: every string, as Compose Multiplatform resources
// (src/commonMain/composeResources), and the code describing a request's
// permissions with them (Permission). Both apps read the strings through the
// generated Res.string.<name> accessors: stringResource() in composables,
// getString() / getStringBlocking() elsewhere.
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.jetbrainsCompose)
    alias(libs.plugins.jetbrainsComposeCompiler)
    alias(libs.plugins.gradle.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
}

dependencies {
    // Compose-specific rules (ModifierMissing, ViewModelForwarding, …) on top of
    // config/detekt/detekt.yml.
    detektPlugins(libs.detekt.compose.rules)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "com.greenart7c3.nostrsigner.commonsui"
        compileSdk {
            version = release(37) { minorApiLevel = 1 }
        }
        minSdk = 26
        // Compose resources ship as Android assets.
        androidResources {
            enable = true
        }
    }
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.compose.multiplatform.resources)
            implementation(libs.compose.multiplatform.runtime)
            implementation(libs.compose.multiplatform.ui)
            implementation(libs.compose.multiplatform.ui.graphics)
            implementation(libs.compose.multiplatform.ui.unit)
            // runBlocking in getStringBlocking.
            implementation(libs.kotlinx.coroutines.core)
            // Permission's JSON form.
            implementation(libs.kotlinx.serialization.json)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.greenart7c3.nostrsigner.commonsui"
    generateResClass = always
}

configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "androidx.savedstate" && requested.version == "1.3.3") {
            useVersion("1.5.0")
        }
        if (requested.group == "androidx.core" && requested.name == "core-ktx" && requested.version == "1.13.1") {
            useVersion(libs.versions.coreKtx.get())
        }
    }
}

kover {
    reports {
        total {
            verify {
                rule {
                    // Just below the line coverage :commonsui's own tests reach (99.7%),
                    // the generated resource accessors excluded. A ratchet: raise it
                    // when coverage improves, never lower it to make a change pass.
                    minBound(99)
                }
            }
        }
    }
}
