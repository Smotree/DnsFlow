import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "ru.dnsflow.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.dnsflow.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionName = "2.10"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 64-bit phones only (every phone of the last years): the native ML libraries for each
        // extra CPU type almost double the APK, and updates download over a slow VPN.
        ndk { abiFilters += listOf("arm64-v8a") }

        // Token that may only open issues in the DnsFlow repository, for crash reports. It lives in
        // signing/github.properties (not in git); without it crashes are kept on the phone only.
        val githubProps = rootProject.file("signing/github.properties").takeIf { it.exists() }
            ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
        buildConfigField("String", "ISSUES_TOKEN", "\"${githubProps?.getProperty("issuesToken").orEmpty()}\"")
    }


    // Release key lives in signing/ (not in git). Without it the release falls back to the debug key.
    val signingProps = rootProject.file("signing/keystore.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    signingConfigs {
        if (signingProps != null) create("release") {
            storeFile = rootProject.file(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        // Test build: installs next to the working app (own id, own data) as "Приёмка (тест)",
        // never offers updates and never files crash reports. Instrumented tests run on it.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-тест"
            resValue("string", "app_name", "Приёмка (тест)")
            buildConfigField("String", "ISSUES_TOKEN", "\"\"")
        }
        release {
            resValue("string", "app_name", "Приёмка")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    val camerax = "1.4.2"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.android.gms:play-services-nearby:19.3.0")

    val room = "2.7.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")


    testImplementation("junit:junit:4.13.2")
    // Real org.json for unit tests of the sync messages (android.jar only has stubs).
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
