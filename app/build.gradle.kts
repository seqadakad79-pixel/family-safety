plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.familysafety.app"
    compileSdk = 34
    defaultConfig { applicationId = "com.familysafety.app"; minSdk = 24; targetSdk = 34; versionCode = 12; versionName = "1.2" }
    buildTypes {
        debug { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") }
        release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
