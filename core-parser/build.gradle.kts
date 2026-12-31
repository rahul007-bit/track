// core-parser: PURE Kotlin — no Android dependencies, ever.
// Owns: sender trust gate, rules engine, fingerprint, (later) linking verdicts.
// Tested with made-up messages.

plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(17)
}

// Justification: JUnit 5 = test runner.
dependencies {
    testImplementation(kotlin("test"))
    // Justification: rules.json is configuration data; Gson maps it annotation-first, no codegen.
    implementation("com.google.code.gson:gson:2.11.0")
}
