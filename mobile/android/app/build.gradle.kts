plugins {
    // AGP 9.1.1 bundles D8/R8 9.1.31, which supports LiteRT-LM's Kotlin 2.4 metadata.
    id("com.android.application") version "9.1.1"
    // This also sets the Kotlin version used by AGP's built-in Kotlin support.
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0"
}

// Play uploads: Tools/build-play-bundle.sh reads the password from the macOS keychain.
val uploadStore = providers.environmentVariable("AMICO_UPLOAD_STORE").orNull
val uploadPassword = providers.environmentVariable("AMICO_UPLOAD_PASSWORD").orNull
val voiceIdentityPrototype = providers.gradleProperty("voiceIdentityPrototype").orNull == "true"

android {
    // Keep the source namespace stable for the native Whisper JNI bindings.
    namespace = "org.amicoscript.phase0"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    ndkVersion = "28.2.13676358"
    defaultConfig {
        // The legacy org.amicoscript.phase0 install remains a separate app with its own data.
        applicationId = "org.amicoscript"
        minSdk = 29
        targetSdk = 36
        versionCode = 32
        versionName = "0.32-beta"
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
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the upload key this is sideload only, signed with the local development key.
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
        }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    testOptions.unitTests.isIncludeAndroidResources = true // The screens under test read their own texts.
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
val playUpdate = "com.google.android.play:app-update:2.1.0"
val playUpdateNotices by configurations.creating { isCanBeConsumed = false; isTransitive = false }
val playServicesNotices by configurations.creating { isCanBeConsumed = false; isTransitive = false }

abstract class ExtractPlayNotices : DefaultTask() {
    @get:InputFile abstract val playUpdate: RegularFileProperty
    @get:InputFile abstract val playServices: RegularFileProperty
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @get:javax.inject.Inject abstract val archives: org.gradle.api.file.ArchiveOperations

    @TaskAction fun extract() {
        val notice = outputDirectory.file("Google-Play-LICENSE.txt").get().asFile
        notice.parentFile.mkdirs()
        notice.outputStream().buffered().use { out ->
            out.write("""
                Google Play In-App Updates (app-update and core-common)
                Play Core Software Development Kit Terms of Service:
                https://developer.android.com/guide/playcore/license

                Google Play services (play-services-basement and play-services-tasks)
                Android Software Development Kit License:
                https://developer.android.com/studio/terms.html

                These Google libraries are separate from the MIT-licensed AmicoScript source code.
                The terms and third-party notices shipped with the libraries follow.

            """.trimIndent().toByteArray())
            // app-update includes all core-common notices. Both Play services AARs have identical notices.
            for ((file, entry) in listOf(playUpdate to "LICENSE", playServices to "third_party_licenses.txt")) {
                out.write("\n\n".toByteArray())
                archives.zipTree(file).matching { include(entry) }.singleFile.inputStream().use { it.copyTo(out) }
            }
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
    val playNotices = tasks.register<ExtractPlayNotices>("extract${variant.name.replaceFirstChar(Char::uppercaseChar)}PlayNotices") {
        playUpdate.set(layout.file(playUpdateNotices.elements.map { it.single().asFile }))
        playServices.set(layout.file(playServicesNotices.elements.map { it.single().asFile }))
        outputDirectory.set(layout.buildDirectory.dir("generated/play-notices/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(playNotices, ExtractPlayNotices::outputDirectory)
}

dependencies {
    liteRtNotices("$liteRtRuntime@aar")
    // YNNPACK, GPU and API 2.5.0 carry byte-identical notices; include a single copy.
    liteRtCoreNotices("com.google.ai.edge.litert:litert-ynnpack:2.5.0@aar")
    implementation(liteRtRuntime)
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.3")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation(playUpdate)
    constraints {
        implementation("androidx.fragment:fragment:1.8.9") {
            because("Play services requests Fragment 1.0.0, which predates Activity Result support")
        }
    }
    playUpdateNotices("$playUpdate@aar")
    playServicesNotices("com.google.android.gms:play-services-basement:18.1.0@aar")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
