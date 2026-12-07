// App Android "Moneta": client di ezBookkeeping 2.2.0
import java.time.Duration

// Segreti delle release: variabili d'ambiente o, in mancanza, il file .env della radice (ignorato da git). Vedi CLAUDE.md
val dotEnv: Map<String, String> = rootProject.file(".env").takeIf { it.exists() }?.readLines().orEmpty()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") && "=" in it }
    .associate { riga -> riga.substringBefore("=").trim() to riga.substringAfter("=").trim().removeSurrounding("\"").removeSurrounding("'") }
fun segreto(nome: String): String? = System.getenv(nome)?.takeIf { it.isNotBlank() } ?: dotEnv[nome]?.takeIf { it.isNotBlank() }
val githubToken: String = segreto("MONETA_GITHUB_TOKEN").orEmpty()
val keystoreFile = file(segreto("MONETA_KEYSTORE_PATH") ?: "${System.getProperty("user.home")}/.moneta/moneta-release.jks")
val keystorePassword: String? = segreto("MONETA_KEYSTORE_PASSWORD")
val releaseSigning = keystorePassword != null && keystoreFile.exists()

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "it.finanze.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "it.finanze.app"
        minSdk = 31
        targetSdk = 36
        // A ogni rilascio: versionCode +1 e versionName secondo CLAUDE.md, più la voce in CHANGELOG.md
        versionCode = 10
        versionName = "0.4.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Solo il telefono vero (arm64): le librerie native di ML Kit e LiteRT-LM per gli altri processori pesano decine di MB
        ndk { abiFilters += "arm64-v8a" }

        buildConfigField("String", "GITHUB_TOKEN", "\"$githubToken\"")
        buildConfigField("String", "GITHUB_OWNER", "\"leafranger\"")
        buildConfigField("String", "GITHUB_REPO", "\"Moneta\"")
        manifestPlaceholders["appLabel"] = "Moneta"
    }

    signingConfigs {
        if (releaseSigning) {
            create("release") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = "moneta"
                keyPassword = segreto("MONETA_KEY_PASSWORD") ?: keystorePassword
            }
        }
    }

    buildTypes {
        // Senza la chiave la release resta non firmata: scripts/rilascia.ps1 si rifiuta di pubblicarla
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigning) signingConfig = signingConfigs.getByName("release")
            buildConfigField("boolean", "UPDATES_INSTALLABLE", "true")
        }
        // App separata ("Moneta Debug"): convive con quella delle release senza conflitti di firma
        getByName("debug") {
            applicationIdSuffix = ".debug"
            manifestPlaceholders["appLabel"] = "Moneta Debug"
            buildConfigField("boolean", "UPDATES_INSTALLABLE", "false")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // Gli schemi esportati da Room servono ai test di migrazione. Robolectric legge solo gli
    // asset uniti della variante (non quelli del sourceSet "test"): li aggiungiamo a debug,
    // così la release non li contiene.
    sourceSets.getByName("debug").assets.srcDirs(files("$projectDir/schemas"))

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

kotlin {
    jvmToolchain(17)
}

// Un test bloccato (coroutine o Room in attesa) fa fallire la build invece di appenderla
tasks.withType<Test>().configureEach {
    timeout.set(Duration.ofMinutes(5))
}

ksp {
    // Lo schema del database è versionato: serve alle migrazioni delle fasi successive
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":ezb-api"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.coroutines.android)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher)
    implementation(libs.sqlite.ktx)

    implementation(libs.biometric)
    implementation(libs.work.runtime)
    implementation(libs.mlkit.text)
    implementation(libs.litertlm)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)

    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.room.testing)

    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.coroutines.test)
}
