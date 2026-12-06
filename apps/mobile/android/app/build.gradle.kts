import java.util.Properties
import java.security.MessageDigest
import groovy.json.JsonSlurper

plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.parcelize")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

// Only this public, app-restricted Maps SDK key enters the manifest. Never
// bundle .env (it may also contain unrelated credentials) or log its values.
val localEnvironment = Properties().apply {
    val file = rootProject.file("../.env")
    if (file.isFile) file.readText(Charsets.UTF_8).removePrefix("\uFEFF").reader().use { load(it) }
}
val mapsApiKey = (providers.environmentVariable("GOOGLE_MAPS_API_KEY").orNull
    ?: localEnvironment.getProperty("GOOGLE_MAPS_API_KEY")
    ?: localEnvironment.getProperty("google_maps_api_key")
    ?: "").trim().removeSurrounding("\"").removeSurrounding("'")
val apiBaseUrl = (providers.environmentVariable("PACEON_API_BASE_URL").orNull
    ?: localEnvironment.getProperty("PACEON_API_BASE_URL")
    ?: "").trim().removeSurrounding("\"").removeSurrounding("'")
val googleOAuthClientId = (providers.environmentVariable("GOOGLE_OAUTH_SERVER_CLIENT_ID").orNull
    ?: localEnvironment.getProperty("GOOGLE_OAUTH_SERVER_CLIENT_ID")
    ?: localEnvironment.getProperty("GOOGLE_OAUTH_CLIENT_ID")
    ?: "").trim().removeSurrounding("\"").removeSurrounding("'")
val releaseSigningFile = providers.gradleProperty("paceon.releaseSigningProperties").orNull
    ?.let(rootProject::file)
    ?: rootProject.file("key.properties")
val releaseSigning = Properties().apply {
    if (releaseSigningFile.isFile) releaseSigningFile.inputStream().use(::load)
}
fun releaseSigningValue(name: String) = releaseSigning.getProperty(name)?.trim().orEmpty()
fun buildConfigString(value: String) = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

val validateReleaseSigning by tasks.registering {
    group = "verification"
    description = "Fails release builds when signing credentials are absent or invalid."
    doLast {
        if (!releaseSigningFile.isFile) {
            throw GradleException(
                "Release signing properties are missing: ${releaseSigningFile.absolutePath}",
            )
        }
        val required = listOf("keyAlias", "keyPassword", "storeFile", "storePassword")
        val missing = required.filter { releaseSigningValue(it).isEmpty() }
        if (missing.isNotEmpty()) {
            throw GradleException("Release signing properties are empty: ${missing.joinToString()}")
        }
        val configuredStore = file(releaseSigningValue("storeFile"))
        if (!configuredStore.isFile) {
            throw GradleException(
                "Release signing keystore is missing: ${configuredStore.absolutePath}",
            )
        }
    }
}

// Reuse the approved, versioned voice distribution without copying source
// audio into the app tree or packaging the AAC/WAV alternatives.
val bundleRunningVoice by tasks.registering(Sync::class) {
    val distribution = rootProject.file("../../../models/voice-build/out/dist")
    from(distribution) {
        include("manifest_opus_48k.json", "opus_48k/*.opus")
    }
    into(layout.buildDirectory.dir("generated/voiceAssets/voice"))
    doFirst {
        val manifestFile = distribution.resolve("manifest_opus_48k.json")
        check(manifestFile.isFile) { "Approved voice distribution missing: see models/voice-build/README_voice.md" }
        val manifest = JsonSlurper().parse(manifestFile) as Map<*, *>
        check(manifest["voicePackVersion"].toString() == "4" && (manifest["review"] as Map<*, *>)["status"] == "approved") { "Voice pack must be approved v4" }
        for (clip in manifest["clips"] as List<*>) {
            val entry = clip as Map<*, *>
            val file = distribution.resolve(entry["path"].toString()).canonicalFile
            check(file.toPath().startsWith(distribution.canonicalFile.toPath()) && file.isFile) { "Voice clip missing" }
            val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest == (entry["checksum"] as Map<*, *>)["value"]) { "Voice clip checksum mismatch" }
        }
    }
}

android {
    namespace = "com.isixs.paceon"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        // TODO: Specify your own unique Application ID (https://developer.android.com/studio/build/application-id.html).
        applicationId = "com.isixs.paceon"
            // You can update the following values to match your application needs.
        // For more information, see: https://flutter.dev/to/review-gradle-config.
        minSdk = maxOf(flutter.minSdkVersion, 29)
        targetSdk = flutter.targetSdkVersion
        // Uses the version code from pubspec.yaml. When using split APKs, 1000 * ABI_VERSION
        // is added automatically by Flutter. (https://developer.android.com/studio/build/configure-apk-splits#configure-APK-versions)
        // You can force using the value of versionCode by specifying the `-P force-version-code-ignoring-abi=true`
        // flag during build.
        versionCode = flutter.versionCode
        versionName = flutter.versionName
        manifestPlaceholders["GOOGLE_MAPS_API_KEY"] = mapsApiKey
    }

    signingConfigs {
        if (releaseSigningFile.isFile) {
            create("release") {
                keyAlias = releaseSigningValue("keyAlias")
                keyPassword = releaseSigningValue("keyPassword")
                storeFile = releaseSigningValue("storeFile")
                    .takeIf(String::isNotEmpty)
                    ?.let(::file)
                storePassword = releaseSigningValue("storePassword")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "PACEON_API_BASE_URL", buildConfigString(apiBaseUrl.ifEmpty { "https://dev-api.paceon.world/" }))
        }
        release {
            buildConfigField("String", "PACEON_API_BASE_URL", buildConfigString(apiBaseUrl.ifEmpty { "https://api.paceon.world/" }))
            signingConfig = signingConfigs.findByName("release")
        }
    }
    defaultConfig { buildConfigField("String", "GOOGLE_OAUTH_SERVER_CLIENT_ID", buildConfigString(googleOAuthClientId)) }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/voiceAssets").get().asFile)
    buildFeatures { buildConfig = true }
    androidResources { noCompress += listOf("opus", "wav") }
    defaultConfig { buildConfigField("int", "VOICE_PACK_VERSION", "4") }
}

tasks.named("preBuild").configure { dependsOn(bundleRunningVoice) }
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    dependsOn(validateReleaseSigning)
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}

dependencies {
    implementation(files("libs/samsung-health-data-api-1.1.0.aar"))
    implementation("com.google.code.gson:gson:2.13.2")
    val roomVersion = "2.8.5"

    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("androidx.activity:activity:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.room:room-runtime:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
}
