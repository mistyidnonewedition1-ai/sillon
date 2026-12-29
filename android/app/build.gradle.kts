plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "app.localtune"
    compileSdk = 36
    ndkVersion = "30.0.16248370"
    buildFeatures { prefab = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    packaging { jniLibs { pickFirsts += "**/libc++_shared.so" } }
    defaultConfig {
        applicationId = "app.localtune"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "0.11"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_shared" } }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies { implementation("net.java.dev.jna:jna:5.17.0@aar") }

dependencies {
    implementation(files("libs/spotify-app-remote-release-0.8.0.aar"))
    implementation("com.google.code.gson:gson:2.11.0")
    implementation(files("libs/discord_partner_sdk.aar"))
}
