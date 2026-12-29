import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.util.Properties

plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
}

/** Adresse du serveur : -PserverUrl=https://…, ou server.url dans local.properties. Elle n'est pas dans le dépôt. */
val serverUrl: String = providers.gradleProperty("serverUrl").orNull
    ?: rootProject.file("local.properties").takeIf { it.exists() }
        ?.let { file -> Properties().apply { file.inputStream().use(::load) }.getProperty("server.url") }
    ?: ""

/** Version de l'application, lue dans VERSION_APK à la racine du dépôt : 0.2 ou 0.2.1. */
val apkVersion: String = providers.fileContents(rootProject.layout.projectDirectory.file("../../VERSION_APK")).asText.get().trim()
    .also { check(Regex("""\d+\.\d{1,2}(\.\d{1,2})?""").matches(it)) { "VERSION_APK doit contenir un numéro comme 0.2 ou 0.2.1, et non « $it »." } }

/** Android ne compare que ce nombre : 0.2 donne 200, 0.2.1 donne 201, 1.0 donne 10000. */
val apkVersionCode: Int = apkVersion.split(".").map(String::toInt).let { it[0] * 10_000 + it[1] * 100 + (it.getOrNull(2) ?: 0) }

android {
    namespace = "fr.josetorres.listecourses"
    compileSdk = 37

    defaultConfig {
        applicationId = "fr.josetorres.listecourses"
        minSdk = 29
        targetSdk = 37
        versionCode = apkVersionCode
        versionName = apkVersion
        // Adresse de retour après la connexion, connue de Keycloak : la même pour toutes les variantes
        manifestPlaceholders["appAuthRedirectScheme"] = "fr.josetorres.listecourses"
    }

    // La clé de signature reste sur le PC de la personne qui publie : voir README.md
    val keystore = rootProject.file("keystore.properties")
    if (keystore.exists()) {
        val keys = Properties().apply { keystore.inputStream().use(::load) }
        signingConfigs.create("release") {
            storeFile = file(keys.getProperty("storeFile"))
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            // La pile de développement, à travers « adb reverse tcp:8096 tcp:8096 »
            buildConfigField("String", "SERVER", "\"http://localhost:8096\"")
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            buildConfigField("String", "SERVER", "\"$serverUrl\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Comme la version publiée, mais signée avec la clé de débogage et installée à côté d'elle
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".trial"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions.unitTests.isIncludeAndroidResources = true
}

// Sans adresse, l'application installée ne servirait à rien : mieux vaut un échec dès la construction
tasks.matching { it.name == "preReleaseBuild" || it.name == "preTrialBuild" }.configureEach {
    val address = serverUrl
    doFirst { check(address.startsWith("https://") && !address.endsWith("/")) { "Donnez l'adresse du serveur : -PserverUrl=https://…" } }
}

// Sans google-services.json, l'application se construit et fonctionne, sans notifications
googleServices {
    missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN
}

// Chaque version de la base est gardée : une mise à jour ne doit jamais perdre ce qui attend d'être envoyé
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.appauth)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work)
    implementation(libs.location)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
