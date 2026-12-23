import java.io.FileInputStream
import java.util.Properties
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.gradle.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
    alias(libs.plugins.kotlin.ksp)
    alias(libs.plugins.jetbrainsComposeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

android {
    namespace = "com.greenart7c3.nostrsigner"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    // AGP strips native libraries with this NDK while packaging, so it is an
    // APK input: pinned (and installed by the reproducibility Dockerfile) so
    // release and verification builds strip identically across AGP bumps.
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.greenart7c3.nostrsigner"
        minSdk = 26
        versionCode = libs.versions.amberVersionCode.get().toInt()
        versionName = libs.versions.amberVersionName.get()

        buildConfigField("boolean", "IS_FDROID_BUILD", "false")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    lint {
        // Any new warning fails the build (enforced by the pre-commit/pre-push hooks and CI)
        warningsAsErrors = true
        abortOnError = true
        ignoreTestSources = true
        checkGeneratedSources = false
        checkReleaseBuilds = false
        disable += listOf(
            "MissingTranslation",
            "LocalContextGetResourceValueCall",
            // Version bumps are handled deliberately, not because a hook went red the
            // day a new release was published
            "AndroidGradlePluginVersion",
            "GradleDependency",
            "NewerVersionAvailable",
            // Resource shrinking is a release-packaging decision, tracked separately
            "NotShrinkingResources",
        )
    }

    androidResources {
        // Still @Incubating in AGP.
        @Suppress("UnstableApiUsage")
        localeFilters += listOf(
            "bn-rBD",
            "cs",
            "cy-rGB",
            "da-rDK",
            "de",
            "el-rGR",
            "en-rGB",
            "eo",
            "es",
            "es-rES",
            "es-rMX",
            "es-rUS",
            "et-rEE",
            "fa",
            "fi-rFI",
            "fo-rFO",
            "fr",
            "fr-rCA",
            "gu-rIN",
            "hi-rIN",
            "hr-rHR",
            "hu",
            "in",
            "in-rID",
            "it-rIT",
            "iw-rIL",
            "ja",
            "kk-rKZ",
            "ko-rKR",
            "ks-rIN",
            "ku-rTR",
            "lt-rLT",
            "ne-rNP",
            "nl",
            "nl-rBE",
            "pcm-rNG",
            "pl-rPL",
            "pt-rBR",
            "pt-rPT",
            "ru",
            "ru-rUA",
            "sa-rIN",
            "sl-rSI",
            "so-rSO",
            "sr-rSP",
            "ss-rZA",
            "sv-rSE",
            "sw-rKE",
            "sw-rTZ",
            "ta",
            "th",
            "tr",
            "uk",
            "ur-rIN",
            "uz-rUZ",
            "vi-rVN",
            "zh",
            "zh-rCN",
            "zh-rHK",
            "zh-rSG",
            "zh-rTW",
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    if (System.getenv("SIGN_RELEASE") != null) {
        val keystorePropertiesFile = rootProject.file("keystore.properties")
        val keystoreProperties = Properties()
        keystoreProperties.load(FileInputStream(keystorePropertiesFile))

        signingConfigs {
            create("release") {
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
            }
        }
    }

    buildTypes {
        release {
            if (System.getenv("SIGN_RELEASE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isMinifyEnabled = true
            resValue("string", "app_name", "@string/app_name_release")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-DEBUG"
            resValue("string", "app_name", "@string/app_name_debug")
        }
    }

    flavorDimensions += "version"

    productFlavors {
        register("free") {
            isDefault = true
            dimension = "version"
        }
        // Keeps the online applicationId, like every offline APK released before
        // 7.0.0: the offline build replaces an installed Amber (keeping its accounts)
        // instead of installing a second copy, so installs made from the releases page
        // or Obtainium keep updating in place.
        register("offline") {
            dimension = "version"
        }
        // The same offline app with an applicationId of its own, for the separate
        // "Amber Offline" Zapstore listing: Zapstore identifies an app by its
        // applicationId, so that listing cannot publish the online one. CI builds it
        // and keeps only the arm64-v8a APK, the one zapstore-offline.yaml publishes.
        register("offlinezapstore") {
            dimension = "version"
            applicationIdSuffix = ".offline"
        }
        // Online variant (same network stack as `free`) built and uploaded by CI on
        // every push so changes can be installed and reviewed per commit. The distinct
        // applicationId suffix lets it sit side-by-side with a production install.
        register("benchmark") {
            dimension = "version"
            applicationIdSuffix = ".benchmark"
            versionNameSuffix = "-BENCHMARK"
        }
    }

    // Built-in Tor (Arti) for the online flavors: TorManager, the JNI bridge and
    // the prebuilt libamber_arti.so of every ABI split (built by tools/arti/build.sh).
    sourceSets {
        listOf("free", "benchmark").forEach { flavor ->
            named(flavor) {
                kotlin.directories.add("src/tor/java")
                jniLibs.directories.add("src/tor/jniLibs")
            }
        }
        // The Zapstore flavor is the offline app: it reuses the offline manifest that
        // strips the network permissions and the offline TorManager stub.
        named("offlinezapstore") {
            manifest.srcFile("src/offline/AndroidManifest.xml")
            kotlin.directories.add("src/offline/java")
        }
        // Room's MigrationTestHelper reads the exported schemas (room.schemaLocation)
        // from the instrumented tests' assets.
        named("androidTest") {
            assets.directories.add("$projectDir/schemas")
        }
    }

    val enableAbiSplits = providers.gradleProperty("enableAbiSplits").map { it.toBoolean() }.orNull
        ?: gradle.startParameter.taskNames.any { task ->
            val shortName = task.substringAfterLast(':')
            shortName.contains("Release", ignoreCase = true) ||
                shortName.contains("bundle", ignoreCase = true) ||
                shortName == "assemble" ||
                shortName == "build"
        }

    splits {
        abi {
            isEnable = enableAbiSplits
            reset()
            include("x86", "x86_64", "arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
        jniLibs.useLegacyPackaging = true
        // Already stripped by tools/arti/build.sh; ship it byte-identical to the
        // committed file so it can be checked against a rebuild of tools/arti.
        jniLibs.keepDebugSymbols += "**/libamber_arti.so"
    }
}

// The benchmark flavor is built as a release APK, where the release build type's
// resValue sets app_name to "Amber". Build-type resValues take precedence over
// product-flavor resValues, so override app_name here via the variant API (the
// highest-priority tier) to give the side-by-side benchmark install its own
// launcher name. The offline flavors get their own name the same way, so an offline
// install is not mistaken for the online one.
androidComponents {
    val freeDebugOnly = gradle.startParameter.taskNames.isNotEmpty() &&
        gradle.startParameter.taskNames.any { task ->
            task.contains("kover", ignoreCase = true) ||
                task == "lint" ||
                task.endsWith(":lint") ||
                task.contains("FreeDebug", ignoreCase = true)
        } &&
        gradle.startParameter.taskNames.all { task ->
            val shortName = task.substringAfterLast(':')
            shortName.contains("kover", ignoreCase = true) ||
                shortName == "test" ||
                shortName == "lint" ||
                shortName == "unusedCode" ||
                shortName.startsWith("ktlint") ||
                shortName.contains("FreeDebug", ignoreCase = true)
        }
    if (freeDebugOnly) {
        beforeVariants(selector().all()) { variantBuilder ->
            if (variantBuilder.name != "freeDebug") {
                variantBuilder.enable = false
            }
        }
    }
    // benchmark is only built as a release APK (benchmark-apk.yml) and compiles the
    // exact same sources as `free`; offlinezapstore compiles the exact same sources
    // as `offline` (only adding an applicationId suffix, with its debug manifest
    // checked by check-offline-permissions.yml). Skip their duplicate debug/test
    // variants so `./gradlew test` and `./gradlew assembleDebug` do not repeat work.
    beforeVariants(selector().withFlavor("version" to "benchmark")) { variantBuilder ->
        if (variantBuilder.buildType == "debug") {
            variantBuilder.enable = false
        }
        variantBuilder.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
        variantBuilder.deviceTests[com.android.build.api.variant.DeviceTestBuilder.ANDROID_TEST_TYPE]?.enable = false
    }
    beforeVariants(selector().withBuildType("release")) { variantBuilder ->
        variantBuilder.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
    }
    beforeVariants(selector().withFlavor("version" to "offline")) { variantBuilder ->
        variantBuilder.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
        variantBuilder.deviceTests[com.android.build.api.variant.DeviceTestBuilder.ANDROID_TEST_TYPE]?.enable = false
    }
    beforeVariants(selector().withFlavor("version" to "offlinezapstore")) { variantBuilder ->
        variantBuilder.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
        variantBuilder.deviceTests[com.android.build.api.variant.DeviceTestBuilder.ANDROID_TEST_TYPE]?.enable = false
    }
    onVariants(selector().all()) { variant ->
        variant.components.forEach { component ->
            val variantCap = component.name.replaceFirstChar { it.uppercaseChar() }
            val kotlinCompileName = "compile${variantCap}Kotlin"
            val javaCompileName = "compile${variantCap}JavaWithJavac"
            val detektTaskName = "detekt$variantCap"
            val baselineTaskName = "detektBaseline$variantCap"
            val isOfflineMain = component.name == "offlineDebug"
            val resolvedKotlinCompileName = if (isOfflineMain) "compileFreeDebugKotlin" else kotlinCompileName
            val resolvedJavaCompileName = if (isOfflineMain) "compileFreeDebugJavaWithJavac" else javaCompileName
            tasks.withType<dev.detekt.gradle.Detekt>()
                .matching { it.name == detektTaskName }
                .configureEach {
                    val kotlin = tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile>(resolvedKotlinCompileName)
                    if (isOfflineMain) {
                        val offlineDir = layout.projectDirectory.dir("src/offline/java").asFile
                        val torStatusFile = layout.projectDirectory.file("src/main/java/com/greenart7c3/nostrsigner/service/TorStatus.kt").asFile
                        include { details ->
                            details.isDirectory || details.file.startsWith(offlineDir) || details.file == torStatusFile
                        }
                        classpath.setFrom(kotlin.map { it.libraries })
                    } else {
                        classpath.setFrom(
                            kotlin.map { it.libraries },
                            tasks.named<JavaCompile>(resolvedJavaCompileName).flatMap { it.destinationDirectory },
                        )
                    }
                }
            tasks.withType<dev.detekt.gradle.DetektCreateBaselineTask>()
                .matching { it.name == baselineTaskName }
                .configureEach {
                    val kotlin = tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile>(resolvedKotlinCompileName)
                    if (isOfflineMain) {
                        val offlineDir = layout.projectDirectory.dir("src/offline/java").asFile
                        val torStatusFile = layout.projectDirectory.file("src/main/java/com/greenart7c3/nostrsigner/service/TorStatus.kt").asFile
                        include { details ->
                            details.isDirectory || details.file.startsWith(offlineDir) || details.file == torStatusFile
                        }
                        classpath.setFrom(kotlin.map { it.libraries })
                    } else {
                        classpath.setFrom(
                            kotlin.map { it.libraries },
                            tasks.named<JavaCompile>(resolvedJavaCompileName).flatMap { it.destinationDirectory },
                        )
                    }
                }
        }
    }
    onVariants(selector().withFlavor("version" to "benchmark")) { variant ->
        variant.resValues.put(
            variant.makeResValueKey("string", "app_name"),
            com.android.build.api.variant.ResValue("@string/app_name_benchmark"),
        )
    }
    listOf("offline", "offlinezapstore").forEach { flavor ->
        onVariants(selector().withFlavor("version" to flavor)) { variant ->
            val name = if (variant.buildType == "debug") "app_name_offline_debug" else "app_name_offline"
            variant.resValues.put(
                variant.makeResValueKey("string", "app_name"),
                com.android.build.api.variant.ResValue("@string/$name"),
            )
        }
    }
}

// Every `:app` variant compiles the same ~300 Compose files in the single shared
// Kotlin daemon. Cap concurrent `:app` Kotlin compilations at 2 so multi-variant
// builds (Kover coverage, release builds) never pile 4+ full compiles onto the
// daemon at once and hit OutOfMemoryError.
abstract class AppKotlinCompileLimiter : BuildService<BuildServiceParameters.None>

val appKotlinCompileLimiter = gradle.sharedServices.registerIfAbsent(
    "appKotlinCompileLimiter",
    AppKotlinCompileLimiter::class.java,
) {
    maxParallelUsages.set(2)
}

tasks.withType<KotlinCompile>().configureEach {
    usesService(appKotlinCompileLimiter)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

tasks.matching {
    it.name.startsWith("ksp") &&
        (it.name.endsWith("UnitTestKotlin") || it.name.endsWith("AndroidTestKotlin"))
}.configureEach {
    enabled = false
}

tasks.matching {
    it.name.contains("Ktlint", ignoreCase = true) &&
        (
            it.name.contains("BenchmarkSourceSet") ||
                it.name.contains("OfflinezapstoreSourceSet") ||
                it.name.contains("TestFixtures")
            )
}.configureEach {
    enabled = false
}

dependencies {
    // Compose-specific rules (ModifierMissing, ViewModelForwarding, …) on top of
    // config/detekt/detekt.yml.
    detektPlugins(libs.detekt.compose.rules)
    implementation(project(":common"))
    implementation(project(":commonsui"))
    implementation(libs.quartz) {
        exclude(group = "net.java.dev.jna")
    }
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.jna) {
        artifact {
            type = "aar"
        }
    }

    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.ui)
    implementation(libs.ui.tooling.preview)

    // Navigation
    implementation(libs.navigation.compose)

    implementation(libs.material3)
    implementation(libs.material.icons.core)

    implementation(libs.appcompat)
    implementation(libs.work.runtime.ktx)
    implementation(libs.material3.window)
    implementation(libs.paging.common)
    implementation(libs.paging.compose)
    implementation(libs.paging.runtime)

    testImplementation(libs.junit)
    // Tests reach private suspend helpers through kotlin.reflect.full.
    testImplementation(libs.kotlin.reflect)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    // JVM-side native secp256k1 so unit tests can exercise ECDH (NIP-44 v3).
    testImplementation(libs.secp256k1.jni.jvm)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ui.test.junit4)
    androidTestImplementation(libs.room.testing)
    debugImplementation(libs.leakcanary)
    debugImplementation(libs.ui.tooling)
    debugImplementation(libs.ui.test.manifest)

    implementation(libs.security.crypto.ktx)

    // Lifecycle
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.ktx)

    // For QR generation
    implementation(libs.core)
    implementation(libs.zxing.android.embedded)

    // Biometrics
    implementation(libs.biometric.ktx)

    ksp(libs.room.compiler)
    implementation(libs.room.ktx)
    implementation(libs.room.runtime)
    implementation(libs.room.paging)

    "freeImplementation"(libs.okhttp)
    "freeImplementation"(libs.okhttpCoroutines)

    // benchmark mirrors the `free` online network stack
    "benchmarkImplementation"(libs.okhttp)
    "benchmarkImplementation"(libs.okhttpCoroutines)

    // Load images from the web.
    implementation(libs.coil.compose)
    // view GIFs
    implementation(libs.coil.gif)
    // view svgs
    implementation(libs.coil.svg)
    // enables network for coil
    implementation(libs.coil.okhttp)

    implementation(libs.storage)

    implementation(libs.datastore.preferences)
    implementation(libs.security.crypto)

    implementation(libs.lifecycle.process)
    implementation(libs.kotlinx.collections.immutable)
}

kover {
    reports {
        total {
            verify {
                rule {
                    // Just below the line coverage the app's unit tests reach (16.0%,
                    // free and offline debug). A ratchet: raise it
                    // when coverage improves, never lower it to make a change pass.
                    minBound(15)
                }
            }
        }
    }
}
