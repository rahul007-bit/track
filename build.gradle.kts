// Root build — per-module builds do the real work.
// Dependency rule (anti-slop): every dependency added anywhere needs a one-line justification.
plugins {
    kotlin("jvm") version "2.3.0" apply false
    // Justification: AGP builds the Android app module (9.x line — required for Gradle 9.9.2,
    // since AGP 8.x relies on Gradle internal APIs removed in Gradle 9.6).
    id("com.android.application") version "9.5.3" apply false
    // Justification: KSP runs the Room annotation processor (2.3.x line supports AGP 9).
    id("com.google.devtools.ksp") version "2.3.14" apply false
    // Justification: Compose compiler (required since Kotlin 2.0 when Compose is enabled).
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.0" apply false
}

subprojects {
    tasks.withType<Test>().configureEach {
        // Measured fastest on the 16-core dev laptop; 6 was slower.
        maxParallelForks = 4
    }
}
