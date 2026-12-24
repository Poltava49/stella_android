plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "com.samantha.assistant"
    compileSdk = 36
    defaultConfig { applicationId = "com.samantha.assistant"; minSdk = 33; targetSdk = 36; versionCode = 1; versionName = "0.1.0"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"; testInstrumentationRunnerArguments["clearPackageData"] = "true" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    testOptions { execution = "ANDROIDX_TEST_ORCHESTRATOR" }
    lint { abortOnError = true; warningsAsErrors = true }
}
dependencies {
    implementation(project(":core"))
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestUtil("androidx.test:orchestrator:1.5.1")
}
