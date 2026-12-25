import java.util.Properties

plugins {
    id("com.android.application") version "8.12.3"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

// Firma della release (docs/development.md): da signing.properties, o dal file che «signing.file» indica in local.properties, tutti e due non
// tracciati; se mancano, dalle variabili d'ambiente CASADOC_STORE_FILE e simili. Nel file il nome può avere un prefisso, e il percorso
// della chiave parte da dove sta lui. Senza chiave la release si costruisce non firmata: mai con la chiave di debug, che non si
// installerebbe sopra la versione precedente.
fun propertiesOf(f: File) = Properties().apply { if (f.isFile) f.inputStream().use { load(it) } }
val signingFile = file(propertiesOf(file("local.properties")).getProperty("signing.file") ?: "signing.properties")
val signingData = propertiesOf(signingFile)
fun signingValue(key: String): String? =
    (signingData.entries.firstOrNull { (name, _) -> "$name" == key || "$name".endsWith("_$key") }?.value?.toString() ?: System.getenv("CASADOC_$key"))
        ?.takeIf { it.isNotBlank() }
val signingKeys = listOf("STORE_FILE", "STORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")
val signingMissing = signingKeys.filter { signingValue(it) == null }
val signingReady = signingMissing.isEmpty()

// le lingue dell'app sono le cartelle values-xx coi testi, più l'inglese di values: nessun altro elenco da tenere
val languages = listOf("en") + file("src/main/res").listFiles().orEmpty()
    .filter { it.resolve("strings_common.xml").exists() && it.name.startsWith("values-") }.map { it.name.removePrefix("values-") }.sorted()

android {
    namespace = "net.maxeo.casadoc"
    compileSdk = 35

    defaultConfig {
        applicationId = "net.maxeo.casadoc"
        minSdk = 29
        targetSdk = 35
        versionCode = 11
        versionName = "0.4.7"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // per sceglierle nelle impostazioni (l10n/AppLanguage): «pt-rBR» diventa «pt-BR»
        buildConfigField("String", "LANGUAGES", "\"${languages.joinToString(",") { it.replace("-r", "-") }}\"")
    }

    androidResources {
        // delle altre lingue si tolgono anche i testi dei componenti. Android 13 le mostra nelle sue impostazioni (l'elenco si
        // genera da solo, vedi res/resources.properties)
        localeFilters += languages
        generateLocaleConfig = true
    }

    signingConfigs {
        create("release") {
            if (signingReady) {
                storeFile = signingFile.parentFile.resolve(signingValue("STORE_FILE")!!)
                storePassword = signingValue("STORE_PASSWORD")
                keyAlias = signingValue("KEY_ALIAS")
                keyPassword = signingValue("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // i telefoni veri e l'emulatore
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // testo dalle immagini e archivi hanno una libreria per ogni processore: con tutte l'app peserebbe più del doppio
            ndk { abiFilters += "arm64-v8a" }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signingReady) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // in francese e portoghese «one» vale anche per zero, ma le frasi senza numero («Un document ajouté») con zero non si mostrano
        disable += "ImpliedQuantity"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += setOf("META-INF/*.version", "kotlin/**", "DebugProbesKt.bin")
    }
}

// Senza chiave la release esce lo stesso, e si dice. Una chiave data a metà è invece uno sbaglio: ci si ferma.
tasks.configureEach {
    if (name == "preReleaseBuild") {
        doFirst {
            if (signingMissing.size == signingKeys.size) logger.warn("No signing key: the release APK will be unsigned (casadoc-release-unsigned.apk). See docs/development.md.")
            else if (!signingReady) throw GradleException("Incomplete signing key, missing: ${signingMissing.joinToString()}. See docs/development.md.")
        }
    }
}

// libarchive 1.1.7 dichiara di volere l'SDK 37 solo perché è costruita con quello: dentro ha solo metodi nativi. La versione prima
// non lo chiede, ma le mancano le correzioni di sicurezza di libarchive 3.8.8. Da togliere quando compileSdk arriva a 37.
tasks.matching { it.name.startsWith("check") && it.name.endsWith("AarMetadata") }.configureEach { enabled = false }

tasks.withType<Test>().configureEach {
    // lo strumento del PC, per le prove nei due sensi (CasadocInteropTest)
    systemProperty("casadoc.tool", file("tools/casadoc.mjs").absolutePath)
    maxHeapSize = "512m"
    // -Ppreview="file;file": li apre nella pagina vera e ne lascia le immagini in build/preview (view/PreviewTest); con
    // -PpreviewLanguage=de sono in un'altra lingua (la cartella è values-de)
    (project.findProperty("preview") as String?)?.let {
        systemProperty("preview.files", it)
        systemProperty("preview.language", project.findProperty("previewLanguage") ?: "")
        systemProperty("preview.python", System.getenv("PREVIEW_PYTHON") ?: "python")
        outputs.upToDateWhen { false }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("org.brotli:dec:0.1.2")
    // per scrivere la firma dentro i PDF (a mostrarli basta Android)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // video e audio dei file: niente moduli di rete. «ui» solo per disegnare i sottotitoli. Dalla 1.10 vuole compileSdk 36
    val media3 = "1.9.5"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // per riconoscere il testo nelle immagini: il modello è dentro l'app, senza rete (i permessi che porta li toglie il manifesto)
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // lo scanner di documenti di Google: qui c'è solo chi lo apre, il resto sta nei servizi di Google del telefono
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // libarchive: rar, 7z, tar e gli altri archivi che Java non sa leggere, e gli zip con password
    implementation("me.zhanghai.android.libarchive:library:1.1.7")
    testImplementation("junit:junit:4.13.2")
    // rilegge i codici a barre dei biglietti (view/card/barcode); nell'app non entra
    testImplementation("com.google.zxing:core:3.5.3")
    // solo per gli archivi, che sul PC non si provano (il codice nativo c'è solo per Android)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
