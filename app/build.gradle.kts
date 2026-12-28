plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "app.topline"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.topline"
        minSdk = 31
        targetSdk = 35
        versionCode = 8
        versionName = "1.0"
    }
    buildFeatures { aidl = true; buildConfig = true }
    // Compressed code makes the download about half the size.
    packaging { dex { useLegacyPackaging = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("com.google.android.material:material:1.13.0")
    implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
}
