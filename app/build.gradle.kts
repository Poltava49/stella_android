plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "com.samantha.assistant"
    compileSdk = 36
    defaultConfig { applicationId = "com.samantha.assistant"; minSdk = 33; targetSdk = 36; versionCode = 1; versionName = "0.1.0" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = true; warningsAsErrors = true }
}
dependencies { implementation(project(":core")) }
