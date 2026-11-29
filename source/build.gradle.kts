// Shared build tools for both parts. The Android tooling (AGP) is only loaded when an Android SDK is present –
// so the core can also be built without Android.
buildscript {
    val androidPresent: Boolean = System.getenv("ANDROID_HOME") != null ||
        System.getenv("ANDROID_SDK_ROOT") != null ||
        rootDir.resolve("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }

    repositories {
        if (androidPresent) google()
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
        if (androidPresent) classpath("com.android.tools.build:gradle:8.10.1")
    }
}
