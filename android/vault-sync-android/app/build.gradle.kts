import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun loadOptionalProperties(file: File): Properties {
    val props = Properties()
    if (file.isFile) {
        file.inputStream().use { props.load(it) }
    }
    return props
}

val releaseProps = loadOptionalProperties(rootProject.file("release.properties"))
val keystoreProps = loadOptionalProperties(rootProject.file("keystore.properties"))

fun resolveConfig(key: String, default: String = ""): String {
    val fromFile = releaseProps.getProperty(key)?.trim()
    if (!fromFile.isNullOrEmpty()) return fromFile
    val fromGradle = project.findProperty(key)?.toString()?.trim()
    if (!fromGradle.isNullOrEmpty()) return fromGradle
    val fromEnv = System.getenv(key)?.trim()
    if (!fromEnv.isNullOrEmpty()) return fromEnv
    return default
}

fun resolveSigning(propKey: String, envKey: String): String? {
    val fromFile = keystoreProps.getProperty(propKey)?.trim()
    if (!fromFile.isNullOrEmpty()) return fromFile
    val fromEnv = System.getenv(envKey)?.trim()
    if (!fromEnv.isNullOrEmpty()) return fromEnv
    return null
}

fun quoteJava(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "") + "\""

val prodDriveUrl = resolveConfig("VAULT_PROD_DRIVE_URL")
val prodAiUrl = resolveConfig("VAULT_PROD_AI_URL")
val prodAllowedHosts = resolveConfig("VAULT_PROD_ALLOWED_HOSTS")
val prodSpkiPins = resolveConfig("VAULT_PROD_SPKI_PINS")
val prodServerPubKeyB64u = resolveConfig("VAULT_PROD_SERVER_PUBKEY_B64U")
val prodStrictSig = resolveConfig(
    "VAULT_PROD_STRICT_SIG",
    default = if (prodServerPubKeyB64u.isNotBlank()) "true" else "false"
).equals("true", ignoreCase = true)
val prodAuthBoundBio = resolveConfig(
    "VAULT_PROD_AUTH_BOUND_BIO",
    default = if (prodDriveUrl.isNotBlank() || prodServerPubKeyB64u.isNotBlank()) "true" else "false"
).equals("true", ignoreCase = true)

val releaseStoreFilePath = resolveSigning("storeFile", "VAULT_KEYSTORE_PATH")
val releaseStorePassword = resolveSigning("storePassword", "VAULT_KEYSTORE_PASSWORD")
val releaseKeyAlias = resolveSigning("keyAlias", "VAULT_KEY_ALIAS")
val releaseKeyPassword = resolveSigning("keyPassword", "VAULT_KEY_PASSWORD")
val hasReleaseSigning = !releaseStoreFilePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "ir.jklqw.vaultsync"
    compileSdk = 37

    defaultConfig {
        applicationId = "ir.jklqw.vaultsync"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "VAULT_PROD_DRIVE_URL", quoteJava(prodDriveUrl))
        buildConfigField("String", "VAULT_PROD_AI_URL", quoteJava(prodAiUrl))
        buildConfigField("String", "VAULT_PROD_ALLOWED_HOSTS", quoteJava(prodAllowedHosts))
        buildConfigField("String", "VAULT_PROD_SPKI_PINS", quoteJava(prodSpkiPins))
        buildConfigField("String", "VAULT_PROD_SERVER_PUBKEY_B64U", quoteJava(prodServerPubKeyB64u))
        buildConfigField("boolean", "VAULT_PROD_STRICT_SIG", prodStrictSig.toString())
        buildConfigField("boolean", "VAULT_PROD_AUTH_BOUND_BIO", prodAuthBoundBio.toString())
    }

    signingConfigs {
        create("release") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            if (hasReleaseSigning) {
                storeFile = file(releaseStoreFilePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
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
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            excludes += "/META-INF/BCKEY.DSA"
            excludes += "/META-INF/BCKEY.SF"
            excludes += "/META-INF/BC2048KE.DSA"
            excludes += "/META-INF/BC2048KE.SF"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.activity:activity-compose:1.8.2")

    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80.2")

    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
