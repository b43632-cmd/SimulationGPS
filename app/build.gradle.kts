import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProperties = Properties().apply {
    val propertiesFile = rootProject.file("local.properties")
    if (propertiesFile.exists()) propertiesFile.inputStream().use { load(it) }
}
val mapsApiKey = providers.gradleProperty("MAPS_API_KEY")
    .orElse(providers.environmentVariable("MAPS_API_KEY"))
    .orElse(provider { localProperties.getProperty("MAPS_API_KEY", "") })
    .map { it.trim() }

val validateMapsConfiguration = tasks.register("validateMapsConfiguration") {
    group = "verification"
    description = "Rejects builds with a missing or placeholder Maps SDK key."
    doLast {
        val key = mapsApiKey.get()
        check(key.matches(Regex("AIza[A-Za-z0-9_-]{35}"))) {
            "Set a valid MAPS_API_KEY in local.properties, the environment, or a Gradle property. " +
                "The key must allow Maps SDK for Android and this APK's package name + signing SHA-1."
        }
    }
}
tasks.configureEach {
    if (name == "preBuild") dependsOn(validateMapsConfiguration)
}

android {
    namespace = "com.example.mocklocation"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.mocklocation"
        minSdk = 24
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey.get()
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {

    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.6.2")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    // Google Maps
    implementation("com.google.android.gms:play-services-maps:18.2.0")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}
