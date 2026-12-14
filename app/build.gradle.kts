import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Clave de Google para las fichas de Google (Places UI Kit). Es opcional: sin ella, la ficha de un
// sitio sigue como siempre, con el botón Reseñas que abre Google Maps. Va en una línea
//   NEONNAV_PLACES_API_KEY=AIza...
// en local.properties (en la carpeta del proyecto; no se sube a GitHub) o en el gradle.properties de
// tu usuario (C:\Users\<tú>\.gradle\gradle.properties, que manda sobre local.properties).
// Nunca en este archivo ni en el gradle.properties del proyecto: esos sí se suben a GitHub.
// Ojo: una línea vacía en el de tu usuario no cuenta (se usa la de local.properties).
val placesApiKey: String = providers.gradleProperty("NEONNAV_PLACES_API_KEY").orNull?.takeIf { it.isNotBlank() }
    ?: rootProject.file("local.properties").takeIf { it.exists() }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }.getProperty("NEONNAV_PLACES_API_KEY")
    }
    ?: ""

android {
    namespace = "com.neonnav"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.neonnav"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "PLACES_API_KEY", "\"${placesApiKey.trim()}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Uso personal: la versión release se firma con la clave de depuración para poder instalarla sin más.
            signingConfig = signingConfigs.getByName("debug")
            // Solo procesadores de móvil (fuera x86 de emuladores): APK bastante más pequeño.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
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
        viewBinding = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("com.google.android.material:material:1.12.0")

    // Android Auto (Car App Library)
    implementation("androidx.car.app:app:1.7.0")

    // Motor de mapas vectoriales, 100% personalizable
    implementation("org.maplibre.gl:android-sdk:11.13.5")

    implementation("com.google.android.gms:play-services-location:21.3.0")

    // Fichas de Google (Places UI Kit), solo si hay clave. La 5.0.0 es la última que va con Kotlin 2.0:
    // las 5.1 y siguientes piden un Kotlin más nuevo, y las 6.x además Compose.
    implementation("com.google.android.libraries.places:places:5.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Pruebas automáticas (pantallas de Android Auto y simulación de conducción)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.car.app:app-testing:1.7.0")
}
