plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "de.isolarwidget"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.isolarwidget"
        minSdk = 26
        targetSdk = 35
        // Versionsnummer = GitHub-Lauf: steigt mit jedem CI-Build (Play verlangt eine neue Nummer je Upload).
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "0.1.$build"
        // Muss exakt der Redirect-URL entsprechen, die im iSolarCloud-Developer-Portal hinterlegt ist.
        manifestPlaceholders["oauthScheme"] = "isolarwidget"
        manifestPlaceholders["oauthHost"] = "oauth"
    }

    // Fester Debug-Key im Repo (kein Geheimnis): jede CI-APK hat dieselbe Signatur,
    // so lässt sich eine neue Version über die alte installieren, ohne Daten zu verlieren.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Play-Upload-Schlüssel aus den Repo-Secrets (SIGNING_KEYSTORE_B64 / SIGNING_PASSWORD, Alias "isolar").
        // Ohne Secrets wird das Release mit dem Debug-Key signiert und muss vor dem Play-Upload neu signiert werden.
        val uploadKeystore = System.getenv("SIGNING_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
        if (uploadKeystore != null) {
            create("upload") {
                storeFile = uploadKeystore
                storePassword = System.getenv("SIGNING_PASSWORD")
                keyAlias = "isolar"
                keyPassword = System.getenv("SIGNING_PASSWORD")
            }
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("debug") }
        release {
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
            // Ohne R8: Retrofit/Serialisierung laufen dann sicher wie im getesteten Debug-Build.
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.work.runtime.ktx)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.datastore.preferences)
    implementation(libs.security.crypto)
    implementation(libs.androidx.browser)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
}
