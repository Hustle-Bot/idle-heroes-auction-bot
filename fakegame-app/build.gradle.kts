import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Nov 11: the fake game as an Android app – only for the emulator test on GitHub (never on the phone).
// Shows the images from :fakegame-core (real screenshot pieces) and reacts to taps like the game.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.hustlebot.ihauctionbot.fakegame.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.hustlebot.ihauctionbot.fakegame"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1"
    }

    // The real test images as assets (the fake game builds its images from them).
    sourceSets["main"].assets.srcDir("../testimages")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":fakegame-core"))
}
