plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// From ~/.gradle/gradle.properties or -P, never committed.
val relayApiBase = providers.gradleProperty("relayApiBase").getOrElse("https://relay.invalid")
// The "Use another email" choice needs a mail provider on the server; off until it has one.
val relayMail = providers.gradleProperty("relayMail").getOrElse("false")
val relayStoreFile = providers.gradleProperty("relayStoreFile").orNull
val relayStorePassword = providers.gradleProperty("relayStorePassword").orNull
val relayKeyAlias = providers.gradleProperty("relayKeyAlias").orNull
val relayKeyPassword = providers.gradleProperty("relayKeyPassword").orNull
val canSign = listOf(relayStoreFile, relayStorePassword, relayKeyAlias, relayKeyPassword)
    .all { !it.isNullOrEmpty() }

// `My devices` needs app/google-services.json (git-ignored). Without it the app still builds
// and the feature stays hidden.
val hasFirebase = file("google-services.json").exists()
if (hasFirebase) {
    apply(plugin = "com.google.gms.google-services")
} else {
    logger.warn("app/google-services.json is missing: building without My devices.")
}

android {
    namespace = "org.andypandy.relay"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.andypandy.relay"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        buildConfigField("String", "RELAY_API_BASE", "\"$relayApiBase\"")
        buildConfigField("boolean", "RELAY_MAIL", relayMail)
        buildConfigField("boolean", "HAS_FIREBASE", hasFirebase.toString())
        if (!hasFirebase) {
            // The google-services plugin generates it from the json; code reads it either way.
            resValue("string", "default_web_client_id", "")
        }
    }
    signingConfigs {
        if (canSign) {
            create("release") {
                storeFile = file(relayStoreFile!!)
                storePassword = relayStorePassword
                keyAlias = relayKeyAlias
                keyPassword = relayKeyPassword
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Unsigned when the signing properties are absent; assembleRelease still works.
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("com.googlecode.libphonenumber:libphonenumber:9.0.45")
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.2.1")
    testImplementation("junit:junit:4.13.2")
}
