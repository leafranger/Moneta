// Adapter API per ezBookkeeping 2.2.0: Kotlin puro, senza dipendenze Android
plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // JDK 17: quello installato di default sul laptop e richiesto dal plugin Android (fase 1)
    jvmToolchain(17)
}

dependencies {
    // OkHttp (HttpUrl in EzbConfig) e kotlinx-serialization (DTO) fanno parte dell'API pubblica
    api(libs.serialization.json)
    implementation(libs.coroutines.core)
    api(libs.okhttp)
    implementation(libs.okhttp.logging)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform {
        // I test di contratto parlano col server vero: si lanciano solo con contractTest
        excludeTags("contract")
    }
}

// Test contro ezBookkeeping vero; senza EBK_TEST_TOKEN vengono saltati
val contractTest by tasks.registering(Test::class) {
    description = "Test di contratto contro ezBookkeeping 2.2.0 (variabili EBK_TEST_*)"
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("contract") }
    outputs.upToDateWhen { false }
    testLogging { events("passed", "skipped", "failed") }
}
