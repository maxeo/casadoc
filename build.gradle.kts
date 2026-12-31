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

// i servizi con accesso nel browser (docs/development.md): identificativi pubblici, non segreti. Chi non c'è non compare nell'app
fun cloudId(key: String): String = (propertiesOf(file("local.properties")).getProperty(key) ?: System.getenv(key)).orEmpty().trim()
    .also { if (!Regex("[A-Za-z0-9._-]*").matches(it)) throw GradleException("$key: only letters, digits, dots, dashes and underscores") }

// le lingue dell'app sono le cartelle values-xx coi testi, più l'inglese di values: nessun altro elenco da tenere
val languages = listOf("en") + file("src/main/res").listFiles().orEmpty()
    .filter { it.resolve("strings_common.xml").exists() && it.name.startsWith("values-") }.map { it.name.removePrefix("values-") }.sorted()

android {
    namespace = "net.maxeo.casadoc"
    compileSdk = 36

    defaultConfig {
        applicationId = "net.maxeo.casadoc"
        minSdk = 29
        targetSdk = 36
        versionCode = 22
        versionName = "0.4.14.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // per sceglierle nelle impostazioni (l10n/AppLanguage): «pt-rBR» diventa «pt-BR»
        buildConfigField("String", "LANGUAGES", "\"${languages.joinToString(",") { it.replace("-r", "-") }}\"")
        for (key in listOf("CLOUD_GOOGLE_CLIENT_ID", "CLOUD_GOOGLE_SCOPE", "CLOUD_DROPBOX_APP_KEY", "CLOUD_ONEDRIVE_CLIENT_ID")) buildConfigField("String", key, "\"${cloudId(key)}\"")
    }

    // i PSD di prova servono anche a quelle sul dispositivo
    sourceSets.getByName("androidTest").assets.srcDir("src/test/resources/photoedit")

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

    // PROVA 1B. -Pproof: la versione pubblicata (con R8) ma con un nome suo, che si installa accanto a CasaDoc senza toccarne i dati, firmata con la
    // chiave di debug e buona anche per l'emulatore: le misure fatte in debug sarebbero più lente del vero
    val proof = project.hasProperty("proof")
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
            if (proof) {
                ndk { abiFilters += "x86_64" }
                applicationIdSuffix = ".proof"
                versionNameSuffix = "-proof"
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    // i file difficili inventati, gli stessi sul PC e sul dispositivo (docs/development.md)
    for (tests in listOf("test", "androidTest")) sourceSets.getByName(tests).java.srcDir("src/cases/java")

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // dal bundle lo Store manda solo le lingue del telefono: quelle scelte nell'app (l10n/AppLanguage) mancherebbero
    bundle {
        language { enableSplit = false }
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
        // LiteRT sulla scheda grafica: 6,7 MB, e qui si usa solo il processore
        jniLibs.excludes += "**/libLiteRtClGlAccelerator.so"
    }
}

// L'informativa sulla privacy si legge anche dentro l'app, senza rete. Il testo è uno solo, quello di store/privacy: si copia nelle risorse a
// ogni compilazione, «en.md» come testo di riserva e le altre lingue nella loro cartella (it.md in raw-it).
abstract class PrivacyText : DefaultTask() {
    @get:InputDirectory abstract val source: DirectoryProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun copy() {
        val out = output.get().asFile
        out.deleteRecursively()
        for (f in source.get().asFile.listFiles().orEmpty().filter { it.extension == "md" }) {
            val folder = if (f.nameWithoutExtension == "en") "raw" else "raw-" + f.nameWithoutExtension.replace("-", "-r")
            f.copyTo(out.resolve("$folder/privacy.md"), overwrite = true)
        }
    }
}

val privacyText = tasks.register<PrivacyText>("privacyText") {
    source.set(layout.projectDirectory.dir("store/privacy"))
    output.set(layout.buildDirectory.dir("generated/privacy"))
}

androidComponents {
    onVariants { it.sources.res?.addGeneratedSourceDirectory(privacyText, PrivacyText::output) }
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

// libarchive-android 1.1.7 dichiara di volere l'SDK 37 solo perché è costruita con quello: dentro ha solo metodi nativi. Da togliere quando
// compileSdk arriva a 37.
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
    // -Pcodes=cartella: che cosa legge il lettore di codici nelle sue immagini (code/CodeFolderTest), in build/codes-folder.md
    (project.findProperty("codes") as String?)?.let {
        systemProperty("codes.folder", it)
        outputs.upToDateWhen { false }
    }
    // -Pmeasure=cartella: tempo e memoria dei file difficili (cases/HardCasesTest), con -Ponly=xlsx,ods solo di alcuni
    (project.findProperty("measure") as String?)?.let {
        systemProperty("measure.folder", it)
        systemProperty("measure.only", project.findProperty("only") ?: "")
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
    // chiude la rete alle WebView anche dove blockNetworkLoads non arriva (ui/SealedWeb.kt)
    implementation("androidx.webkit:webkit:1.14.0")
    // per scrivere la firma dentro i PDF (a mostrarli basta Android)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Argon2, per la password delle copie di sicurezza: è già qui dentro per i PDF, non aggiunge niente
    implementation("org.bouncycastle:bcprov-jdk15to18:1.87")
    // per i PDF: con sé porta bcutil. Le tre parti di Bouncy Castle vanno sempre alla stessa versione
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.87")
    // i file cifrati a blocchi della cassaforte (vault/): R8 ne tiene solo quello schema
    implementation("com.google.crypto.tink:tink-android:1.24.0")
    // video e audio dei file: niente moduli di rete. «ui» solo per disegnare i sottotitoli. Dalla 1.10 vuole compileSdk 36
    val media3 = "1.9.5"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // per tagliare e convertire: video in mp4, e le foto in avif dove il telefono ha il codificatore
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    // il fotogramma del fermo immagine, letto come lo legge l'esportazione: lo porta già transformer
    implementation("androidx.media3:media3-inspector:$media3")
    implementation("androidx.heifwriter:heifwriter:1.1.0")
    // il taglio rimonta da sé i video con più tracce audio
    implementation("androidx.media3:media3-muxer:$media3")
    // per riconoscere il testo nelle immagini: i modelli sono dentro l'app, senza rete (i permessi che porta li toglie il manifesto)
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
    // lo scanner di documenti di Google: qui c'è solo chi lo apre, il resto sta nei servizi di Google del telefono
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // chiede al Play Store se c'è una versione nuova, quando l'app viene da lì (updates/)
    implementation("com.google.android.play:app-update:2.1.0")
    // LiteRT, per i modelli dentro l'app (vision/). La 2.1.3 è l'ultima che Kotlin 2.1 sa leggere: dalla 2.1.4 ci vuole il 2.2. Quello che si
    // porta dietro serve solo a scaricare modelli dal Play Store
    implementation("com.google.ai.edge.litert:litert:2.1.3") { isTransitive = false }
    // libarchive: rar, 7z, tar e gli altri archivi che Java non sa leggere, e gli zip con password
    // libarchive-android 1.1.7 con libarchive 3.8.12 al posto della 3.8.8: come si rifà è in tools/libarchive
    implementation(files("libs/libarchive-android-1.1.7-3.8.12.aar"))
    // cartelle remote (cloud/): HTTP con PROPFIND, SFTP e SMB
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.mwiede:jsch:2.28.10")
    // le stesse classi di Bouncy Castle arrivano già da pdfbox-android, con un altro nome di libreria
    implementation("com.hierynomus:smbj:0.15.0") { exclude(group = "org.bouncycastle") }
    // legge i codici QR e a barre (code/CodeReader): tutto Java, non parla con nessuno. Rilegge anche quelli disegnati in view/card/barcode
    implementation("com.google.zxing:core:3.5.4")
    testImplementation("junit:junit:4.13.2")
    // solo per gli archivi, che sul PC non si provano (il codice nativo c'è solo per Android)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
