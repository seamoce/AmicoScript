buildscript {
    // LiteRT-LM uses Kotlin 2.4 metadata. Keep AGP and pin a compatible D8/R8.
    repositories { google(); mavenCentral() }
    dependencies { classpath("com.android.tools:r8:9.1.31") }
}

plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.4.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0"
}

// Play uploads: Tools/build-play-bundle.sh reads the password from the macOS keychain.
val uploadStore = providers.environmentVariable("AMICO_UPLOAD_STORE").orNull
val uploadPassword = providers.environmentVariable("AMICO_UPLOAD_PASSWORD").orNull
val voiceIdentityPrototype = providers.gradleProperty("voiceIdentityPrototype").orNull == "true"

android {
    // Keep the source namespace stable for the native Whisper JNI bindings.
    namespace = "org.amicoscript.phase0"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    ndkVersion = "28.2.13676358"
    defaultConfig {
        // The legacy org.amicoscript.phase0 install remains a separate app with its own data.
        applicationId = "org.amicoscript"
        minSdk = 29
        targetSdk = 36
        versionCode = 22
        versionName = "0.22-beta"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "VOICE_IDENTITY_PROTOTYPE", "false")
        ndk { abiFilters.add("arm64-v8a") }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }
    signingConfigs {
        if (uploadStore != null) create("upload") {
            storeFile = file(uploadStore)
            storePassword = requireNotNull(uploadPassword) { "AMICO_UPLOAD_PASSWORD is missing" }
            keyAlias = "upload"
            keyPassword = uploadPassword
        }
    }
    buildTypes {
        debug {
            // Connected test cleanup must not uninstall the sideload app or its private audio.
            applicationIdSuffix = if (voiceIdentityPrototype) ".voiceidentity" else ".debug"
            if (voiceIdentityPrototype) {
                versionNameSuffix = "-voice-identity"
                buildConfigField("boolean", "VOICE_IDENTITY_PROTOTYPE", "true")
            }
            // Unoptimized whisper.cpp is too slow to test on a real phone.
            externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }
        }
        release {
            // Without the upload key this is sideload only, signed with the local development key.
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
        }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    sourceSets["androidTest"].assets.srcDir("../../ios/Fixtures")
}

kotlin { jvmToolchain(17) }

// Bundle the notices from the exact runtime AAR we distribute, including transitive native notices.
val liteRtRuntime = "com.google.ai.edge.litertlm:litertlm-android:0.21.0"
val liteRtNotices by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
val liteRtCoreNotices by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
abstract class ExtractLiteRtNotices : DefaultTask() {
    @get:InputFile abstract val runtime: RegularFileProperty
    @get:InputFile abstract val core: RegularFileProperty
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @get:javax.inject.Inject abstract val archives: org.gradle.api.file.ArchiveOperations
    @get:javax.inject.Inject abstract val files: FileSystemOperations

    @TaskAction fun extract() {
        files.sync {
            for ((prefix, archive) in listOf("LiteRT-LM" to runtime, "LiteRT" to core)) {
                from(archives.zipTree(archive)) {
                    include("LICENSE", "THIRD_PARTY_NOTICE.txt")
                    rename { if (it == "LICENSE") "$prefix-LICENSE.txt" else "$prefix-THIRD_PARTY_NOTICE.txt" }
                }
            }
            filePermissions { unix("rw-r--r--") }
            into(outputDirectory)
        }
    }
}
androidComponents.onVariants { variant ->
    val extract = tasks.register<ExtractLiteRtNotices>("extract${variant.name.replaceFirstChar(Char::uppercaseChar)}LiteRtNotices") {
        runtime.set(layout.file(liteRtNotices.elements.map { it.single().asFile }))
        core.set(layout.file(liteRtCoreNotices.elements.map { it.single().asFile }))
        outputDirectory.set(layout.buildDirectory.dir("generated/litert-notices/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(extract, ExtractLiteRtNotices::outputDirectory)
}

dependencies {
    liteRtNotices("$liteRtRuntime@aar")
    // YNNPACK, GPU and API 2.5.0 carry byte-identical notices; include a single copy.
    liteRtCoreNotices("com.google.ai.edge.litert:litert-ynnpack:2.5.0@aar")
    implementation(liteRtRuntime)
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation(platform("androidx.compose:compose-bom:2025.08.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.3")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
