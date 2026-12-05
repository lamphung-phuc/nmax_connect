plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

val nmaxPatches = property("nmaxPatches") as String

android {
    namespace = "com.lampp.nmaxconnect"
    packaging {
        resources.excludes += "osmand-*.lib" // OsmAnd's desktop natives, never loaded on a phone
    }
    compileSdk {
        version = release(37)
    }

    // Only the languages the app itself ships.
    androidResources { localeFilters += listOf("en", "vi") }

    defaultConfig {
        applicationId = "com.lampp.nmaxconnect"
        minSdk = 26
        // The map's native library (Cronet) is huge per chip type; -Pabis=x86_64 for an emulator.
        ndk { abiFilters += (findProperty("abis") as String? ?: "arm64-v8a").split(",") }
        targetSdk = 37
        versionCode = 26
        versionName = "1.6.15"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Map data catalogs; each can be overridden with -P<name>=... for local testing.
        mapOf(
            "OBF_MANIFEST_URL" to "obfManifestUrl",
            "OVERLAY_MANIFEST_URL" to "overlayManifestUrl",
            "ADDRESS_MANIFEST_URL" to "addressManifestUrl",
            "PLACES_MANIFEST_URL" to "placesManifestUrl",
            "CELLS_MANIFEST_URL" to "cellsManifestUrl",
            "BASEMAP_MANIFEST_URL" to "basemapManifestUrl",
            "WORLD_BASEMAP_URL" to "worldBasemapUrl",
            "POI_PACK_MANIFEST_URL" to "poiPackManifestUrl",
            "ROAD_FEATURES_MANIFEST_URL" to "roadFeaturesManifestUrl",
            "MAP_FONTS_URL" to "mapFontsUrl",
            "PREBUILT_BASE_URL" to "prebuiltBaseUrl", // Maps/Waze NMAX patched on the PC; empty = no install
        ).forEach { (field, property) ->
            buildConfigField("String", field, "\"${findProperty(property) as String? ?: ""}\"")
        }
    }

    buildTypes {
        // Debug builds (the owner's test phone) read beta.json, which publish-prebuilt.sh writes; --promote copies it
        // to latest.json for release builds.
        debug {
            buildConfigField("String", "PREBUILT_MANIFEST", "\"beta.json\"")
        }
        release {
            buildConfigField("String", "PREBUILT_MANIFEST", "\"latest.json\"")
            // shortcut: signed with the debug key so 1.0.0 installs over dev builds on one phone;
            // switch to a real release keystore before any public release (a key change forces a reinstall).
            signingConfig = signingConfigs.getByName("debug")
            // R8 code + resource shrinking with the default Android keep rules; app rules go in src/main/keepRules/*.keep.
            // 1.0.0 crashed with a partial packageScope setup (IllegalAccessError in kotlin.sequences), so keep it whole.
            // Keep app/build/outputs/mapping/release/mapping.txt per release to read crash stack traces.
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
}

dependencies {
    constraints {
        implementation("org.apache.commons:commons-lang3:3.21.0")
        implementation("com.google.guava:guava:33.7.2-android")
    }

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.hilt.android)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    // Prebuilt, no Maven artifact: scripts/fetch-map-libs.sh
    implementation(files("libs/cronet-155.0.8059.16.aar"))
    implementation(files("libs/osmand-shared-jvm.jar", "libs/gnu-trove-osmand.jar", "libs/kxml2-android.jar"))
    implementation(project(mapOf("path" to ":osmand-shaded", "configuration" to "shadow")))
    implementation(libs.commons.logging)
    implementation(libs.maplibre.android)
    implementation(libs.okhttp)
    implementation(libs.gson)
    // PatcherMain compiles for the PC prebuilt task (:app:patchPrebuilt); the APK itself never patches on the phone.
    compileOnly(libs.morphe.patcher)
    compileOnly(files("libs/nmax-patches.jar"))
    ksp(libs.hilt.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline = file("detekt-baseline.xml") // pre-existing findings; regenerate with ./gradlew detektBaseline
}
ktlint {
    version.set(libs.versions.ktlint.get())
    android.set(true)
    verbose.set(true) // print rule ids, so a finding can be looked up or disabled in .editorconfig
    baseline.set(file("ktlint-baseline.xml")) // pre-existing findings; regenerate with ./gradlew ktlintGenerateBaseline
    // shortcut: ktlint's parser fails on this Vela file (detekt still checks it); drop once ktlint parses it.
    filter { exclude("**/feature/map/core/data/OfflineRank.kt") }
}

// Re-downloads the patches bundle whenever `nmaxPatches` in gradle.properties changes (or the jar is missing).
// The nmax-patches repo is private, so this goes through the gh CLI's login.
val fetchNmaxPatches = tasks.register<Exec>("fetchNmaxPatches") {
    val jar = layout.projectDirectory.file("libs/nmax-patches.jar").asFile
    inputs.property("version", nmaxPatches)
    outputs.file(jar)
    commandLine(
        "gh", "release", "download", "v$nmaxPatches", "--repo", "lamphung-phuc/nmax-patches",
        "--pattern", "patches-$nmaxPatches.mpp", "--output", jar.path, "--clobber",
    )
}
tasks.named("preBuild") { dependsOn(fetchNmaxPatches) }

// PatcherMain (plain JVM code) run on the PC for the prebuilt APKs: scripts/build-prebuilt.sh.
// The jars resolve as standard-JVM variants, apart from the app's Android classpath.
val prebuiltPatcher: Configuration by configurations.creating {
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE, objects.named(TargetJvmEnvironment.STANDARD_JVM))
    }
}
dependencies {
    prebuiltPatcher(libs.morphe.patcher)
    prebuiltPatcher(files("libs/nmax-patches.jar"))
    // PatcherMain is compiled against the app's coroutines, newer than morphe's.
    prebuiltPatcher("org.jetbrains.kotlinx:kotlinx-coroutines-core:${libs.versions.coroutines.get()}")
}
tasks.register<JavaExec>("patchPrebuilt") {
    description = "Runs PatcherMain on this JVM; -PpatchArgs='<package>|<in.apk>|<out.apk>|<keystore>|<work dir>|<abis>'"
    val kotlin = tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileDebugKotlin")
    dependsOn(kotlin)
    classpath = files(kotlin.flatMap { it.destinationDirectory }) + prebuiltPatcher
    mainClass.set("com.lampp.nmaxconnect.core.patcher.PatcherMain")
    maxHeapSize = "4g" // Maps needs about 2.3 GB
    args = (findProperty("patchArgs") as String? ?: "").split("|")
}
