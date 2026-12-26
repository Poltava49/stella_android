plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "com.samantha.assistant"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" } }
    defaultConfig { applicationId = "com.samantha.assistant"; minSdk = 33; targetSdk = 36; versionCode = 6; versionName = "0.4.0-rollback.6"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"; testInstrumentationRunnerArguments["clearPackageData"] = "true" }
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
