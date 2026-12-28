plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Set by the release workflow, for example 1.2.3. Other builds are "dev".
val appVersion = providers.gradleProperty("appVersion").orNull
// Only the release workflow has the key. Without it, release builds are unsigned.
val releaseKeystore = providers.environmentVariable("RELEASE_KEYSTORE_FILE").orNull

/** 1.2.3 becomes 10203, so a later version always has a higher code. */
fun versionCodeOf(version: String): Int {
    val parts = version.split(".").map(String::toInt)
    require(parts.size == 3 && parts[1] < 100 && parts[2] < 100) {
        "$version is not major.minor.patch with minor and patch below 100"
    }
    return parts[0] * 10_000 + parts[1] * 100 + parts[2]
}

android {
    namespace = "com.quint.docscanner"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.quint.docscanner"
        minSdk = 33
        targetSdk = 37
        versionCode = appVersion?.let(::versionCodeOf) ?: 1
        versionName = appVersion ?: "dev"
        // Text recognition adds 7 to 11 MB per processor type, and every phone in use is 64-bit.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        // Committed on purpose: every machine and CI run signs debug builds alike, so they can
        // update each other. The release key never goes into the repo.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("RELEASE_KEYSTORE_PASSWORD").get()
                keyAlias = "docscanner"
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // For the emulator.
            ndk { abiFilters += "x86_64" }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    androidResources {
        // Libraries bring texts in many more languages. With them in the app, a phone set to French and
        // then German would count as served in French, and show the app's own texts in English.
        localeFilters += listOf("de", "en")
    }
    buildFeatures {
        compose = true
    }
    sourceSets {
        // MigrationTestHelper reads the exported schemas from the assets.
        getByName("debug").assets.directories.add("$projectDir/schemas")
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.maxHeapSize = "2g" }
        }
    }
}

/** The app shows the changelog, so it goes into the assets as it is. */
abstract class CopyChangelog : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val changelog: RegularFileProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun copy() {
        changelog.get().asFile.copyTo(assets.file("CHANGELOG.md").get().asFile, overwrite = true)
    }
}

val copyChangelog = tasks.register<CopyChangelog>("copyChangelog") {
    changelog = rootProject.layout.projectDirectory.file("CHANGELOG.md")
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyChangelog, CopyChangelog::assets) }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime)
    // A beta, but the only viewer from Google that runs inside the app.
    implementation(libs.androidx.pdf.compose)
    implementation(libs.androidx.pdf.document.service)
    implementation(libs.mlkit.document.scanner)
    // Bundles its model, unlike the Google Play services variant, so nothing has to be downloaded.
    implementation(libs.mlkit.text.recognition)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockito.core)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.espresso.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.work.testing)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
