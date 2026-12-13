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

// w CI versionCode = numer uruchomienia + 1, versionName = 1.0.<numer uruchomienia> (tag v1.0.<numer>)
val appVersionCode: Int? = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.let { it + 1 }
    ?: providers.gradleProperty("versionCode").orNull?.toIntOrNull()

val repoUrl = "https://github.com/Yevheniimakhota/KtoTanej"

// plik ofert z zadania „Oferty z gazetek” (gałąź data); fork może podać własny: -PfeedUrl=https://…/feed.json
val feedUrl: String = providers.gradleProperty("feedUrl").orNull
    ?: "https://raw.githubusercontent.com/Yevheniimakhota/KtoTanej/data/feed.json"

android {
    namespace = "pl.ktotaniej"
    compileSdk = 36

    defaultConfig {
        applicationId = "pl.ktotaniej"
        minSdk = 26
        targetSdk = 36
        // numer wersji: w CI numer uruchomienia (rośnie z każdym pushem), lokalnie -PversionCode=…;
        // bez żadnego z nich – 1 (tylko debug, release przerywa budowę, patrz niżej)
        versionCode = appVersionCode ?: 1
        versionName = "1.0.${(appVersionCode ?: 1) - 1}"
        buildConfigField("String", "UPDATE_URL", "\"$repoUrl/releases/latest/download/version.json\"")
        buildConfigField("String", "RELEASES_URL", "\"$repoUrl/releases/latest\"")
        buildConfigField("String", "FEED_URL", "\"$feedUrl\"")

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
            // aktualizacja z GitHub Releases (przy publikacji w Google Play – wyłączyć w osobnym flavorze)
            buildConfigField("boolean", "SELF_UPDATE", "true")
        }
        debug {
            // standardowy klucz debug; osobny identyfikator – instaluje się obok wersji z Releases
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // wersja z Releases to inny pakiet i inny klucz – debug jej nie instaluje
            buildConfigField("boolean", "SELF_UPDATE", "false")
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
    // sprawdzanie aktualizacji w tle raz na dobę
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    testImplementation("junit:junit:4.13.2")
    // zrzuty ekranu w testach (Robolectric + Roborazzi) – bez emulatora
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.46.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.46.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

gradle.taskGraph.whenReady {
    val release = allTasks.any { it.project == project && Regex("(assemble|bundle|package|install)Release").matches(it.name) }
    if (release && appVersionCode == null) {
        throw GradleException(
            "KtoTaniej: wersja release potrzebuje numeru wersji – w CI to GITHUB_RUN_NUMBER, lokalnie podaj " +
                "-PversionCode=<numer większy niż zainstalowany> (np. ./gradlew :app:assembleRelease -PversionCode=500).",
        )
    }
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
// Zrzuty ekranu: domyślnie porównanie z wzorcami z src/test/screenshots (różnice → build/outputs/roborazzi);
// -Proborazzi.record=true zapisuje nowe wzorce zamiast porównywać
val recordScreenshots = providers.gradleProperty("roborazzi.record").orNull == "true"
val screenshotBaselines = layout.projectDirectory.dir("src/test/screenshots")

tasks.withType<Test>().configureEach {
    useJUnit {
        if (screenshotTests) includeCategories("pl.ktotaniej.ScreenshotTests")
        else excludeCategories("pl.ktotaniej.ScreenshotTests")
    }
    if (recordScreenshots) {
        systemProperty("roborazzi.test.record", "true")
        outputs.upToDateWhen { false }
    } else {
        systemProperty("roborazzi.test.verify", "true")
    }
    // ScreenshotModeTest sprawdza, że bez tej flagi Roborazzi porównuje, a nie nadpisuje wzorce
    systemProperty("ktotaniej.screenshots.record", recordScreenshots.toString())
    systemProperty("roborazzi.compare.output.dir", layout.buildDirectory.dir("outputs/roborazzi").get().asFile.absolutePath)
    inputs.files(fileTree(screenshotBaselines)).withPropertyName("screenshotBaselines").withPathSensitivity(PathSensitivity.RELATIVE)
    if (robolectricDir.listFiles()?.any { it.name.endsWith(".jar") } == true) {
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", robolectricDir.absolutePath)
    }
    maxHeapSize = "3g"
}

// Zrzuty do README: ./gradlew :app:updateDocsScreenshots kopiuje wzorce z src/test/screenshots do docs/screenshots
tasks.register<Copy>("updateDocsScreenshots") {
    group = "documentation"
    description = "Kopiuje wzorcowe zrzuty ekranu do docs/screenshots"
    from(screenshotBaselines) { include("*.png") }
    into(rootProject.layout.projectDirectory.dir("docs/screenshots"))
}
