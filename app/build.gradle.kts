plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "de.isolarwidget"
    compileSdk = 36

    defaultConfig {
        // Eigene, dauerhafte Play-Store-ID (darf nach der ersten Veröffentlichung nie mehr geändert werden)
        applicationId = "com.pv.meineapp"
        minSdk = 26
        // Play-Vorgabe ab 31.08.2026: neue Apps und Updates müssen Android 16 (API 36) als Ziel haben
        targetSdk = 36
        // CI setzt VERSION_CODE fortlaufend (Play verlangt bei jedem Upload eine höhere Nummer)
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = "1.0.0"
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
        // Upload-Key für Google Play: kommt NUR aus GitHub-Secrets (Umgebungsvariablen), nie aus dem Repo
        val uploadStore = System.getenv("UPLOAD_KEYSTORE_FILE")
        if (uploadStore != null) create("upload") {
            storeFile = file(uploadStore)
            storePassword = System.getenv("UPLOAD_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("UPLOAD_KEY_ALIAS")
            keyPassword = System.getenv("UPLOAD_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            // Test-Version kann neben der Play-Version installiert sein (Name siehe src/debug/res)
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = signingConfigs.findByName("upload")
            // Ohne Code-Verkleinerung: die App ist klein, und so verhält sich die Play-Version exakt wie die Test-Version
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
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
    implementation(libs.car.app)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation("com.squareup.okhttp3:mockwebserver:${libs.versions.okhttp.get()}")
    testImplementation("com.squareup.okhttp3:okhttp-tls:${libs.versions.okhttp.get()}")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
}
