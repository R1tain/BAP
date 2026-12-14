plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

android {
    namespace = "com.r1tain.bap"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    buildFeatures { compose = true }
    defaultConfig {
        applicationId = "com.r1tain.bap"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.environmentVariable("BAP_VERSION_CODE").orNull?.toIntOrNull() ?: 1
        versionName = providers.environmentVariable("BAP_VERSION_NAME").orNull?.takeIf { it.isNotBlank() } ?: "1.0.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        val keystorePath = providers.environmentVariable("BAP_KEYSTORE_PATH").orNull
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.environmentVariable("BAP_KEYSTORE_PASSWORD").orElse("baprelease").get()
                keyAlias = providers.environmentVariable("BAP_KEY_ALIAS").orElse("bap").get()
                keyPassword = providers.environmentVariable("BAP_KEY_PASSWORD").orElse("baprelease").get()
            }
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".dev" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions.unitTests.all {
        val live = providers.environmentVariable("BAP_LIVE").orElse("0").get()
        it.inputs.property("live", live)
        it.environment("BAP_LIVE", live)
        if (live == "1") it.outputs.upToDateWhen { false }
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.9.0")
    implementation("androidx.media3:media3-session:1.9.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
