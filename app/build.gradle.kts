import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

/*
 * Klucz podpisu wersji release NIE leży w repozytorium. Bierzemy go ze zmiennych środowiskowych
 * (GitHub Actions: sekrety KTOTANIEJ_*) albo lokalnie z pliku keystore.properties w katalogu głównym
 * (storeFile, storePassword, keyAlias, keyPassword – plik jest w .gitignore). Bez klucza wersja
 * release budowana jest bez podpisu (app-release-unsigned.apk).
 */
val keystoreProperties = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

fun signingValue(env: String, property: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: keystoreProperties.getProperty(property)?.takeIf { it.isNotBlank() }

data class ReleaseKey(val file: String, val storePassword: String, val alias: String, val keyPassword: String)

val releaseKey: ReleaseKey? = run {
    val file = signingValue("KTOTANIEJ_KEYSTORE_FILE", "storeFile")
    val storePassword = signingValue("KTOTANIEJ_KEYSTORE_PASSWORD", "storePassword")
    val alias = signingValue("KTOTANIEJ_KEY_ALIAS", "keyAlias")
    val keyPassword = signingValue("KTOTANIEJ_KEY_PASSWORD", "keyPassword")
    if (file != null && storePassword != null && alias != null && keyPassword != null) {
        ReleaseKey(file, storePassword, alias, keyPassword)
    } else null
}

android {
    namespace = "pl.ktotaniej"
    compileSdk = 36

    defaultConfig {
        applicationId = "pl.ktotaniej"
        minSdk = 26
        targetSdk = 36
        // w GitHub Actions numer kompilacji rośnie z każdym pushem – aktualizacja „na wierzch”
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
        versionCode = 1 + build
        versionName = "1.0.$build"

        // tylko procesory ARM (praktycznie wszystkie telefony) – APK 3× mniejszy
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        // ten sam klucz w każdej wersji z CI – kolejne wersje instalują się jako aktualizacja
        if (releaseKey != null) {
            create("release") {
                storeFile = rootProject.file(releaseKey.file)
                storePassword = releaseKey.storePassword
                keyAlias = releaseKey.alias
                keyPassword = releaseKey.keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseKey != null) signingConfigs.getByName("release") else null
        }
        debug {
            // standardowy klucz debug; osobny identyfikator – instaluje się obok wersji z Releases
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // skompresowane biblioteki natywne ML Kit – mniejszy plik do pobrania
        jniLibs.useLegacyPackaging = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")

    val camerax = "1.4.2"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // ML Kit – modele wbudowane w aplikację (działa bez Google Play Services)
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")

    testImplementation("junit:junit:4.13.2")
    // zrzuty ekranu w testach (Robolectric + Roborazzi) – bez emulatora
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.46.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.46.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

if (releaseKey == null) {
    gradle.taskGraph.whenReady {
        if (allTasks.any { it.project == project && it.name.contains("Release") }) {
            logger.warn(
                "KtoTaniej: brak klucza podpisu (KTOTANIEJ_KEYSTORE_FILE, KTOTANIEJ_KEYSTORE_PASSWORD, " +
                    "KTOTANIEJ_KEY_ALIAS, KTOTANIEJ_KEY_PASSWORD albo keystore.properties) – " +
                    "wersja release będzie NIEPODPISANA (app-release-unsigned.apk) i nie da się jej zainstalować.",
            )
        }
    }
}

// Robolectric pobiera obraz Androida sam. Jeśli plik leży w .robolectric/ (np. za proxy),
// używamy go offline.
val robolectricDir = rootProject.file(".robolectric")

// -Pscreenshots: tylko testy zrzutów ekranu (kategoria ScreenshotTests); bez niego – wszystkie pozostałe
val screenshotTests = providers.gradleProperty("screenshots").isPresent

tasks.withType<Test>().configureEach {
    useJUnit {
        if (screenshotTests) includeCategories("pl.ktotaniej.ScreenshotTests")
        else excludeCategories("pl.ktotaniej.ScreenshotTests")
    }
    systemProperty("roborazzi.test.record", "true")
    if (robolectricDir.listFiles()?.any { it.name.endsWith(".jar") } == true) {
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", robolectricDir.absolutePath)
    }
    maxHeapSize = "3g"
}
