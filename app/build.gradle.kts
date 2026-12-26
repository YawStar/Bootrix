import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val versionFile = rootProject.file("version.properties")
val patch = Properties().apply { versionFile.inputStream().use { load(it) } }
    .getProperty("PATCH").trim().toInt()

android {
    namespace = "com.yawstar.bootrix"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.yawstar.bootrix"
        minSdk = 26
        targetSdk = 34
        versionCode = patch
        versionName = "0.0.$patch"
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

tasks.register("bumpPatch") {
    doLast {
        versionFile.writeText(versionFile.readText().replace(Regex("(?m)^PATCH=\\d+"), "PATCH=${patch + 1}"))
        println("Version is now 0.0.${patch + 1}")
    }
}

dependencies {
    // XZ decompression (public domain), for .img.xz and .iso.xz files.
    implementation("org.tukaani:xz:1.9")
}
