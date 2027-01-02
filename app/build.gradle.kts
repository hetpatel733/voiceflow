import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.voiceflow"
    compileSdk = 37
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = "app.voiceflow"
        minSdk = 33
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    // keyboard: voice keyboard without Accessibility. floating: microphone over any keyboard.
    flavorDimensions += "access"
    productFlavors {
        create("keyboard") {
            dimension = "access"
            isDefault = true
            applicationIdSuffix = ".keyboard"
        }
        create("floating") { dimension = "access" }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
            storeFile = file(keystorePath)
            storePassword = System.getenv("STORE_PASSWORD")
            keyAlias = "upload"
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isCrunchPngs = false
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        compose = true
    }
    // Stored uncompressed so speech packs are mapped from the APK instead of copied into memory.
    androidResources { noCompress += listOf("tzf", "onnx") }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = true
    }
}

/** Downloads the offline speech packs once, checks them and unpacks them as app assets. */
abstract class SpeechPacks : DefaultTask() {
    @get:Input abstract val source: Property<String>
    /** File name to SHA-256 of the gzipped download. */
    @get:Input abstract val packs: MapProperty<String, String>
    @get:Internal abstract val cache: DirectoryProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @TaskAction
    fun unpack() {
        val speech = output.get().asFile.resolve("speech").apply { mkdirs() }
        for ((name, hash) in packs.get()) {
            val download = cache.get().asFile.apply { mkdirs() }.resolve("$name.gz")
            if (!download.exists() || sha256(download) != hash) {
                logger.lifecycle("Downloading speech pack $name")
                URI("${source.get()}/$name.gz").toURL().openStream().use { input ->
                    download.outputStream().use { input.copyTo(it) }
                }
                check(sha256(download) == hash) { "Checksum mismatch for $name" }
            }
            GZIPInputStream(download.inputStream().buffered()).use { input ->
                speech.resolve(name).outputStream().use { input.copyTo(it) }
            }
        }
    }
}

// Keep in step with native/build.ps1.
val tinyAsrCommit = "82df8aaa266baacd80f54f80459028dd24e55b31"
val speechPacks =
    tasks.register<SpeechPacks>("speechPacks") {
        source.set("https://raw.githubusercontent.com/dkaraush/tinyasr/$tinyAsrCommit/models")
        packs.set(
            mapOf(
                "gu-bn-pa-si-or-as.tzf" to
                    "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d",
                "en-ru-uk.tzf" to
                    "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
                "tinylid.bin" to
                    "3c5a84e8ef21c8245f07a9fe1f3ea2c0bf1366b2a2db7ecc26668d491ecf8e79",
                "silero_vad.onnx" to
                    "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
            )
        )
        cache.set(gradle.gradleUserHomeDir.resolve("caches/voiceflow-speech/$tinyAsrCommit"))
    }

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(speechPacks, SpeechPacks::output) }
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
