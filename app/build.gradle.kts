plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "com.samantha.assistant"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" } }
    defaultConfig { applicationId = "com.samantha.assistant"; minSdk = 33; targetSdk = 36; versionCode = 7; versionName = "0.6.0"; testInstrumentationRunner = "com.samantha.assistant.WakeAssemblyTestRunner"; testInstrumentationRunnerArguments["clearPackageData"] = "true" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    defaultConfig { ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }
    sourceSets {
        getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/asrAssets"))
        getByName("androidTest").assets.srcDir(layout.buildDirectory.dir("generated/asrTestAssets"))
        getByName("androidTest").assets.srcDir(layout.buildDirectory.dir("generated/llmTestAssets"))
    }
    testOptions { execution = "ANDROIDX_TEST_ORCHESTRATOR" }
    lint { abortOnError = true; warningsAsErrors = true }
}
dependencies {
    implementation(project(":core"))
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.4.1")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestUtil("androidx.test:orchestrator:1.6.1")
}

val prepareAsrAssets by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    commandLine("python3", "tools/prepare_asr_assets.py")
    inputs.file(rootProject.file("tools/prepare_asr_assets.py"))
    inputs.dir(rootProject.file("licenses"))
    outputs.dir(layout.buildDirectory.dir("generated/asrAssets"))
    outputs.dir(layout.buildDirectory.dir("generated/asrTestAssets"))
}
tasks.named("preBuild") { dependsOn(prepareAsrAssets) }

val prepareLlmAssets by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    commandLine("python3", "tools/prepare_llm_assets.py")
    inputs.file(rootProject.file("tools/prepare_llm_assets.py"))
    inputs.dir(rootProject.file("licenses/llm"))
    // Gradle pre-creates declared output directories. Only our verified publisher
    // may create native sources; always verify/recreate them before CMake instead.
    outputs.upToDateWhen { false }
    outputs.dir(layout.buildDirectory.dir("generated/llmTestAssets"))
}
tasks.named("preBuild") { dependsOn(prepareLlmAssets) }
tasks.configureEach {
    if (name.startsWith("configureCMake")) dependsOn(prepareLlmAssets)
}

// Local, separately prepared inputs only. These tasks never install Rust or fetch payloads.
val tinyAsrNativeRoot = providers.gradleProperty("tinyAsrNativeRoot")
    .map { rootProject.file(it) }.orElse(rootProject.file(".native/tinyasr"))
val tinyAsrInputDir = providers.gradleProperty("tinyAsrInputDir")
    .map { rootProject.file(it) }.orElse(rootProject.file(".tinyasr-cache/pair"))
val tinyAsrNativeReceipt = layout.buildDirectory.file("generated/tinyasrVerification/native.json")
val verifyTinyAsrNativeInputs by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    inputs.file(rootProject.file("config/tinyasr/native-inputs.json"))
    inputs.file(rootProject.file("tools/verify_tinyasr_inputs.py"))
    inputs.file(rootProject.file("tools/prepare_tinyasr_assets.py"))
    inputs.file(file("src/main/cpp/tinyasr/tinyasr.h"))
    inputs.dir(tinyAsrNativeRoot)
    outputs.file(tinyAsrNativeReceipt)
    outputs.upToDateWhen { false }
    doFirst {
        commandLine("python3", "-m", "tools.verify_tinyasr_inputs", "native",
            "--config", rootProject.file("config/tinyasr/native-inputs.json"),
            "--root", tinyAsrNativeRoot.get(),
            "--ndk", android.sdkDirectory.resolve("ndk/28.2.13676358"),
            "--jni-header", file("src/main/cpp/tinyasr/tinyasr.h"),
            "--receipt", tinyAsrNativeReceipt.get().asFile)
    }
}
val packageTinyAsrAssets by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    inputs.file(rootProject.file("config/tinyasr/model-manifest.json"))
    inputs.file(rootProject.file("tools/verify_tinyasr_inputs.py"))
    inputs.file(rootProject.file("tools/prepare_tinyasr_assets.py"))
    inputs.dir(rootProject.file("licenses/tinyasr"))
    inputs.dir(tinyAsrInputDir)
    // Only the verified publisher creates its owned pair; Gradle must not pre-create it.
    outputs.file(layout.buildDirectory.file("generated/tinyasrVerification/assets.json"))
    outputs.upToDateWhen { false }
    doFirst {
        commandLine("python3", "-m", "tools.verify_tinyasr_inputs", "assets",
            "--manifest", rootProject.file("config/tinyasr/model-manifest.json"),
            "--inputs", tinyAsrInputDir.get(), "--notices", rootProject.file("licenses/tinyasr"),
            "--output", layout.buildDirectory.dir("generated/tinyasrAssets").get().asFile,
            "--receipt", layout.buildDirectory.file("generated/tinyasrVerification/assets.json").get().asFile)
    }
}
android {
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/tinyasrAssets"))
    // Explicit AAPT defaults except the .* glob: retain the verified ownership marker.
    androidResources.ignoreAssetsPatterns.clear()
    androidResources.ignoreAssetsPatterns += listOf(
        "!.svn", "!.git", "!.ds_store", "!*.scc", "<dir>_*", "!CVS",
        "!thumbs.db", "!picasa.ini", "!*~")
    defaultConfig.externalNativeBuild.cmake.arguments += listOf(
        "-DSAMANTHA_TINYASR_ROOT=${tinyAsrNativeRoot.get().absolutePath}",
        "-DSAMANTHA_TINYASR_INPUTS=${rootProject.file("config/tinyasr/native-inputs.json").absolutePath}",
        "-DSAMANTHA_TINYASR_RECEIPT=${tinyAsrNativeReceipt.get().asFile.absolutePath}")
}
tasks.named("preBuild") { dependsOn(packageTinyAsrAssets, verifyTinyAsrNativeInputs) }
tasks.configureEach {
    if (name.startsWith("configureCMake")) dependsOn(verifyTinyAsrNativeInputs)
    if (name.startsWith("merge") && name.endsWith("Assets")) dependsOn(packageTinyAsrAssets)
}
