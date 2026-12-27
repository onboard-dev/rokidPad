plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.rokidpad.glasses"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.rokidpad.glasses"
        minSdk = 31
        targetSdk = 32
        versionCode = 6
        versionName = "0.5.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { disable += "ExpiredTargetSdkVersion" }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":mozc"))
    testImplementation("junit:junit:4.13.2")
}
