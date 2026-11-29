// Idle Heroes auction bot – two parts:
//   :core – the logic (rules, bids, stop, flow). Plain Kotlin, builds and tests everywhere.
//   :app  – the Android app (accessibility service, floating button, settings).
// :app is only included when an Android SDK is present (on GitHub yes, in a cloud session without SDK no).

rootProject.name = "idle-heroes-bot"

val androidPresent: Boolean = System.getenv("ANDROID_HOME") != null ||
    System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }

dependencyResolutionManagement {
    repositories {
        if (androidPresent) google()
        mavenCentral()
    }
}

include(":core")


// Nov 11: the fake game for the emulator test – only with -Pfakegame=1 (or IH_FAKEGAME=1), so that it can never
// disturb the normal build of the app.
val withFakeGame: Boolean = providers.gradleProperty("fakegame").orNull == "1" || System.getenv("IH_FAKEGAME") == "1"
if (withFakeGame) include(":fakegame-core")
if (androidPresent) {
    include(":app")
    if (withFakeGame) include(":fakegame-app")
} else {
    println("No Android SDK found – only the core (:core) is built and tested.")
}
