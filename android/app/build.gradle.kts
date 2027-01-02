import com.android.build.api.variant.FilterConfiguration

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val repoRoot = rootProject.projectDir.parentFile
val abis = (findProperty("carbogo.abis") as String).split(",").map { it.trim() }.filter { it.isNotEmpty() }
val dataDir = File(rootProject.projectDir, findProperty("carbogo.dataDir") as String)
// Google Play : ./gradlew bundlePlay -Pcarbogo.play → un seul AAB, que Google découpe par ABI.
val play = hasProperty("carbogo.play")
// Nouvelle version de l'app, proposée à l'ouverture. Trois variantes de AppUpdatePrompt, une seule compilée :
// - -Pcarbogo.play : l'écran de Google Play (src/play), seule variante avec un composant non libre ;
// - -Pcarbogo.maj=github : un message vers la page GitHub de la version (src/majGithub) ;
// - sinon, F-Droid et les essais : rien (src/majAucune). F-Droid met l'app à jour lui-même.
val majGithub = !play && findProperty("carbogo.maj") == "github"
val jniLibsDir = layout.buildDirectory.dir("rust/jniLibs")
val uniffiDir = layout.buildDirectory.dir("generated/uniffi/kotlin")
val dataAssetsDir = layout.buildDirectory.dir("generated/carbogoData")

android {
    namespace = "io.github.chatcarbo.carbogo"
    // Compose 2026.12 exige l'API 37.1 au moins.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.chatcarbo.carbogo"
        // Essais internes : ./gradlew assembleDebug -Pcarbogo.essai=v2 donne une app à part,
        // « CarboGO v2 », qui s'installe à côté de la version publiée.
        val essai = findProperty("carbogo.essai") as String?
        essai?.let { applicationIdSuffix = ".$it" }
        manifestPlaceholders["appLabel"] = essai?.let { "CarboGO $it" } ?: "@string/app_name"
        // Réglages > Mesures : mémoire et durées, dans l'app d'essai seulement.
        buildConfigField("boolean", "ESSAI", (essai != null && essai != "beta").toString())
        minSdk = 26
        targetSdk = 36
        // À augmenter tous les deux à chaque version publiée. Le code réel de chaque APK
        // est versionCode × 10 + rang de l'ABI (voir androidComponents plus bas).
        // 8 à 19 restent libres pour des corrections de la V1 (1.0.6 = 7).
        versionCode = 21
        versionName = "2.1.0"
        // Préversion publique de la V2 (-Pcarbogo.essai=beta) : app « CarboGO beta », à côté des
        // autres, avec ses propres numéros. Augmenter de 1 à chaque préversion publiée.
        val beta = 2
        if (essai == "beta") { versionCode = beta; versionName = "2.0.0-beta.$beta" }
        // Adresses publiques du relais temps réel (relay/README.md), données par
        // la CI ou par -Pcarbogo.relayUrl=… ; vides = horaires théoriques seulement.
        fun conf(env: String, prop: String): String =
            (System.getenv(env)?.takeIf { it.isNotBlank() } ?: findProperty(prop) as String? ?: "")
                .trim().trimEnd('/').replace("\"", "")
        buildConfigField("String", "RELAY_URL", "\"${conf("CARBOGO_RELAY_URL", "carbogo.relayUrl")}\"")
        // Horaires de la semaine : releases « donnees-v<format> » publiées par la routine
        // .github/workflows/donnees.yml (un fork peut pointer vers ses propres releases).
        val dataUrl = conf("CARBOGO_DATA_URL", "carbogo.dataUrl").ifEmpty { "https://github.com/ChatCarbo/CarboGO/releases/download" }
        buildConfigField("String", "DATA_URL", "\"$dataUrl\"")
        // HTTP en clair seulement si l'adresse donnée à la main l'exige : essai du premier
        // lancement avec des paquets locaux (version.yml, job « fdroid »).
        manifestPlaceholders["cleartext"] = dataUrl.startsWith("http://").toString()
        buildConfigField("boolean", "PLAY", "false")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Jamais signée ici : la clé reste dans le job « signer » de .github/workflows/version.yml.
        }
        // Version Google Play : la release, sans la permission que Google restreint
        // (src/play/AndroidManifest.xml).
        if (play) {
            create("play") {
                initWith(getByName("release"))
                matchingFallbacks += "release"
                buildConfigField("boolean", "PLAY", "true")
                // Les bibliothèques tierces ont aussi du x86, que le cœur Rust n'a pas.
                ndk { abiFilters += abis }
            }
        }
    }

    // Un APK par ABI : plus petit à télécharger (F-Droid et GitHub Releases).
    splits {
        abi {
            isEnable = !play
            reset()
            include(*abis.toTypedArray())
            isUniversalApk = false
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

    sourceSets.named("main") {
        jniLibs.srcDir(jniLibsDir.get().asFile)
        kotlin.directories += uniffiDir.get().asFile.path
        assets.srcDir(dataAssetsDir.get().asFile)
        if (!play) kotlin.directories += if (majGithub) "src/majGithub/java" else "src/majAucune/java"
    }
    if (majGithub) sourceSets.named("test") { kotlin.directories += "src/majGithubTest/java" }

    androidResources {
        // Les paquets sont déjà compressés en zstd.
        noCompress += "zst"
    }

    testOptions {
        unitTests {
            // Captures d'écran (CapturesTest) : ressources et paquet horaires embarqués.
            isIncludeAndroidResources = true
            all { test ->
                // Le cœur Rust de l'hôte (target/debug), chargé par JNA pendant les tests.
                test.systemProperty("jna.library.path", File(repoRoot, "target/debug").path)
                // Où Robolectric télécharge android-all (miroir au besoin).
                findProperty("carbogo.robolectricRepo")?.let { test.systemProperty("robolectric.dependency.repo.url", it) }
                // ./gradlew testDebugUnitTest -Pcarbogo.captures --tests '*CapturesTest*'
                if (project.hasProperty("carbogo.captures")) {
                    test.systemProperty("carbogo.captures", File(repoRoot, "docs/captures/brut").path)
                    test.systemProperty("roborazzi.test.record", "true")
                    listOf("from", "to", "lang").forEach { k -> findProperty("carbogo.$k")?.let { test.systemProperty("carbogo.$k", it) } }
                }
            }
        }
    }

    dependenciesInfo {
        // F-Droid : pas de bloc de dépendances chiffré par Google dans l'APK.
        includeInApk = false
        includeInBundle = false
    }
}

// F-Droid veut un code de version différent par APK ; Android refuse ensuite tout code plus
// petit : ces rangs ne doivent plus changer après la première version publiée.
// x86_64 ne sert qu'aux émulateurs de la CI.
// L'AAB de Google Play (et son APK d'essai) a son propre rang, 4 : un code différent pour chaque fichier publié.
val abiRank = mapOf("armeabi-v7a" to 1, "arm64-v8a" to 2, "x86_64" to 3)
val playRank = 4

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.find { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
            val rank = abi?.let { abiRank.getValue(it) } ?: if (play) playRank else 0
            output.versionCode.set(output.versionCode.get()?.let { it * 10 + rank })
        }
    }
}

// ---- Cœur Rust ---------------------------------------------------------------

val cargoNdk = tasks.register<Exec>("cargoNdk") {
    description = "Compile carbogo-ffi pour Android avec cargo-ndk"
    workingDir = repoRoot
    val args = mutableListOf("cargo", "ndk")
    abis.forEach { args += listOf("-t", it) }
    args += listOf("-o", jniLibsDir.get().asFile.path, "build", "--profile", "release-android", "-p", "carbogo-ffi")
    commandLine(args)
    inputs.dir(File(repoRoot, "crates"))
    inputs.file(File(repoRoot, "Cargo.lock"))
    outputs.dir(jniLibsDir)
}

val uniffiBindings = tasks.register<Exec>("uniffiBindings") {
    description = "Génère les liaisons Kotlin UniFFI"
    workingDir = repoRoot
    // Bibliothèque de l'hôte, avec ses symboles : la version Android est dépouillée.
    val hostLib = File(repoRoot, "target/debug/" + System.mapLibraryName("carbogo_ffi"))
    commandLine(
        "sh", "-c",
        "cargo build -p carbogo-ffi && cargo run -p carbogo-ffi --bin uniffi-bindgen -- generate " +
            "--library '${hostLib.path}' --language kotlin --no-format --out-dir '${uniffiDir.get().asFile.path}'",
    )
    // Tout le cœur : les tests chargent cette bibliothèque.
    inputs.dir(File(repoRoot, "crates"))
    inputs.file(File(repoRoot, "Cargo.lock"))
    outputs.dir(uniffiDir)
}

// ---- Paquets de données ------------------------------------------------------

val copyData = tasks.register<Sync>("copyData") {
    description = "Embarque les paquets régionaux compressés (carbogo-builder packs)"
    // Seulement les fichiers cités par le manifeste : un dossier de sortie garde les anciens.
    // Une région installée au besoin (elle a une liste d'arrêts) n'embarque que cette liste ;
    // l'app d'essai les embarque toutes, car rien n'est encore publié pour la V2.
    val manifest = File(dataDir, "manifest.json")
    val all = project.hasProperty("carbogo.essai")
    inputs.property("toutes", all)
    val names = if (manifest.exists()) {
        val packs = (groovy.json.JsonSlurper().parse(manifest) as Map<*, *>)["packs"] as List<*>
        packs.flatMap { p ->
            val files = (p as Map<*, *>)["files"] as Map<*, *>
            // L'Île-de-France a sa liste à part (PackEntry::stops) et reste embarquée en entier.
            val keep = if (all || "stops" !in files) files.values + listOfNotNull(p["stops"]) else listOf(files["stops"])
            keep.map { (it as Map<*, *>)["compressed_name"] as String }
        }
    } else {
        emptyList()
    }
    from(dataDir) {
        include(names + "manifest.json")
    }
    into(dataAssetsDir.map { it.dir("data") })
    doFirst {
        if (!File(dataDir, "manifest.json").exists()) {
            logger.warn("CarboGo : aucun paquet de données dans ${dataDir.path} ; l'app proposera de les télécharger au premier lancement.")
        }
    }
}

tasks.named("preBuild") { dependsOn(cargoNdk, uniffiBindings, copyData) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    // Vrai org.json pour lire des réponses PRIM dans les tests JVM (android.jar n'en a que des bouchons).
    testImplementation("org.json:json:20240303")
    // Captures d'écran pour le README (CapturesTest), sans émulateur.
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("net.java.dev.jna:jna:5.19.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    // Vulkan, ou OpenGL ES quand le téléphone n'a pas Vulkan (choisi par MapLibre au lancement) :
    // « android-sdk » seul exige Vulkan et plante sur un téléphone ancien (OnePlus One, Adreno 330).
    implementation("org.maplibre.gl:android-sdk-vulkan-opengl:13.8.0")
    // UniFFI passe par JNA (format aar pour embarquer libjnidispatch.so).
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Non libre : jamais dans les versions de GitHub et de F-Droid.
    if (play) "playImplementation"("com.google.android.play:app-update:2.1.0")
}
