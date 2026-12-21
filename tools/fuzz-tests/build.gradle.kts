// Coverage-guided fuzz tests (Jazzer + JUnit 5) for Amber's untrusted-input
// boundaries: PSBT decoding & sighash policy, NIP-44 v3 crypto & padding,
// nostrconnect:// URIs, NIP-46 request/admission/policy logic, NIP-5F local
// signer lines & JSON-RPC, local WebSocket relay framing & NIP-01 sessions,
// desktop mDNS answers & request details, CLI args, event input, signer
// replies & connection store, and permission JSON.
//
// `./gradlew test` (or `:fuzz-tests:test`) runs every target in regression mode
// against the committed seed and crash-reproducer corpora in src/test/resources.
// `./gradlew :fuzz-tests:fuzz` (or `-PfuzzDuration=2m`) runs every target in
// live coverage-guided fuzzing mode, one JVM fork per target, failing an input
// that runs longer than -PfuzzInputTimeoutSeconds (default 10).
import java.io.File

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.gradle.ktlint)
    alias(libs.plugins.detekt)
}

kotlin {
    jvmToolchain(21)
}

tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileTestKotlin") {
    friendPaths.from(
        rootProject.layout.projectDirectory.file("desktop/build/libs/desktop.jar"),
        rootProject.layout.projectDirectory.file("cli/build/libs/amber-cli.jar"),
    )
}

val fuzzTargets = listOf(
    "PsbtDecode" to "com.greenart7c3.nostrsigner.fuzz.PsbtFuzzTest.fuzzDecodePsbt",
    "PsbtAddress" to "com.greenart7c3.nostrsigner.fuzz.PsbtFuzzTest.fuzzScriptPubKeyToAddress",
    "PsbtSighashPolicy" to "com.greenart7c3.nostrsigner.fuzz.PsbtFuzzTest.fuzzPsbtSighashPolicy",
    "PsbtBuilt" to "com.greenart7c3.nostrsigner.fuzz.PsbtFuzzTest.fuzzBuiltPsbt",
    "Nip44v3Decrypt" to "com.greenart7c3.nostrsigner.fuzz.Nip44v3FuzzTest.fuzzDecrypt",
    "Nip44v3Unpad" to "com.greenart7c3.nostrsigner.fuzz.Nip44v3FuzzTest.fuzzUnpad",
    "Nip44v3RoundTrip" to "com.greenart7c3.nostrsigner.fuzz.Nip44v3FuzzTest.fuzzRoundTrip",
    "Nip44v3Tampered" to "com.greenart7c3.nostrsigner.fuzz.Nip44v3FuzzTest.fuzzTamperedCiphertext",
    "NostrConnectUri" to "com.greenart7c3.nostrsigner.fuzz.NostrConnectUriFuzzTest.fuzzParseNostrConnectUri",
    "RelayUrl" to "com.greenart7c3.nostrsigner.fuzz.NostrConnectUriFuzzTest.fuzzRelayUrl",
    "SanitizeAndRelayAuth" to "com.greenart7c3.nostrsigner.fuzz.NostrConnectUriFuzzTest.fuzzSanitizeAndRelayAuth",
    "Nip46Protocol" to "com.greenart7c3.nostrsigner.fuzz.Nip46ProtocolFuzzTest.fuzzBunkerRequestJson",
    "Nip46StructuredRequest" to "com.greenart7c3.nostrsigner.fuzz.Nip46ProtocolFuzzTest.fuzzStructuredBunkerRequest",
    "Nip46Admission" to "com.greenart7c3.nostrsigner.fuzz.Nip46ProtocolFuzzTest.fuzzAdmission",
    "Nip55Uri" to "com.greenart7c3.nostrsigner.fuzz.Nip55FuzzTest.fuzzNip55Uri",
    "Nip55Extras" to "com.greenart7c3.nostrsigner.fuzz.Nip55FuzzTest.fuzzNip55Extras",
    "Nip55EventJson" to "com.greenart7c3.nostrsigner.fuzz.Nip55FuzzTest.fuzzNip55EventJson",
    "Nip55ProviderQuery" to "com.greenart7c3.nostrsigner.fuzz.Nip55FuzzTest.fuzzNip55ProviderQuery",
    "LocalSignerProtocol" to "com.greenart7c3.nostrsigner.fuzz.LocalSignerProtocolFuzzTest.fuzzNip5fJsonRpc",
    "LocalRelayHandshake" to "com.greenart7c3.nostrsigner.fuzz.LocalRelayFuzzTest.fuzzHandshake",
    "LocalRelayFrames" to "com.greenart7c3.nostrsigner.fuzz.LocalRelayFuzzTest.fuzzWebSocketFrames",
    "LocalRelayCommands" to "com.greenart7c3.nostrsigner.fuzz.LocalRelayFuzzTest.fuzzRelayCommands",
    "LocalRelaySession" to "com.greenart7c3.nostrsigner.fuzz.LocalRelayFuzzTest.fuzzRelaySession",
    "DesktopMdnsAnswers" to "com.greenart7c3.nostrsigner.fuzz.DesktopInputFuzzTest.fuzzMdnsAnswers",
    "DesktopDetailEvent" to "com.greenart7c3.nostrsigner.fuzz.DesktopInputFuzzTest.fuzzDetailEvent",
    "DesktopLocalSignerLines" to "com.greenart7c3.nostrsigner.fuzz.DesktopInputFuzzTest.fuzzLocalSignerLines",
    "CliEventTemplate" to "com.greenart7c3.nostrsigner.fuzz.CliInputFuzzTest.fuzzEventTemplate",
    "CliSignerMessage" to "com.greenart7c3.nostrsigner.fuzz.CliInputFuzzTest.fuzzSignerMessage",
    "CliConnectionStore" to "com.greenart7c3.nostrsigner.fuzz.CliInputFuzzTest.fuzzConnectionStore",
    "CliArgs" to "com.greenart7c3.nostrsigner.fuzz.CliArgsAndPermissionFuzzTest.fuzzCliArgs",
    "PermissionJson" to "com.greenart7c3.nostrsigner.fuzz.CliArgsAndPermissionFuzzTest.fuzzPermissionJson",
    "BackupFile" to "com.greenart7c3.nostrsigner.fuzz.BackupFileFuzzTest.fuzzBackupFile",
)

fun Test.configureIsolatedTestHome(dirName: String) {
    val testHome = layout.buildDirectory.dir(dirName).get().asFile
    environment("XDG_DATA_HOME", File(testHome, "xdg-data").absolutePath)
    environment("APPDATA", File(testHome, "appdata").absolutePath)
    systemProperty("user.home", testHome.absolutePath)
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    doFirst {
        testHome.deleteRecursively()
        testHome.mkdirs()
    }
}

tasks.test {
    useJUnitPlatform()
    environment("JAZZER_FUZZ", "0")
    systemProperty("amber.fuzzTargets", fuzzTargets.joinToString(",") { it.second })
    configureIsolatedTestHome("fuzz-regression-home")
}

val fuzzDuration = providers.gradleProperty("fuzzDuration").orElse("15s")

val fuzzInputTimeoutSeconds = providers.gradleProperty("fuzzInputTimeoutSeconds").orElse("10")

val fuzzTasks = fuzzTargets.map { (name, targetFqn) ->
    tasks.register<Test>("fuzz$name") {
        group = "verification"
        description = "Runs Jazzer coverage-guided fuzzing for $targetFqn."
        testClassesDirs = sourceSets.test.get().output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        useJUnitPlatform()
        maxHeapSize = "1g"
        environment("JAZZER_FUZZ", "1")
        systemProperty("jazzer.instrumentation_includes", "com.greenart7c3.nostrsigner.**:com.vitorpamplona.quartz.**:kotlinx.serialization.json.**")
        systemProperty("jazzer.max_duration", fuzzDuration.get())
        systemProperty("jazzer.internal.arg.0", "fuzz")
        systemProperty("jazzer.internal.arg.1", "-timeout=${fuzzInputTimeoutSeconds.get()}")
        configureIsolatedTestHome("fuzz-home-$name")
        filter {
            includeTestsMatching(targetFqn)
        }
        outputs.upToDateWhen { false }
    }
}

tasks.register("fuzz") {
    group = "verification"
    description = "Runs all Jazzer fuzz targets in coverage-guided fuzzing mode (-PfuzzDuration=15s)."
    dependsOn(fuzzTasks)
}

dependencies {
    testImplementation(project(":common"))
    testImplementation(project(":commonsui"))
    testImplementation(project(":desktop"))
    testImplementation(project(":cli"))
    testImplementation(libs.quartz.jvm)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.secp256k1.jni.jvm)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.jazzer.junit)
}
