import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Un ajuste que no va con el código: del gradle.properties de tu usuario
// (C:\Users\<tú>\.gradle\gradle.properties) o, si no está ahí, del local.properties de la carpeta del
// proyecto. Ninguno de los dos se sube a GitHub. Una línea vacía no cuenta.
fun localSetting(name: String): String? =
    providers.gradleProperty(name).orNull?.takeIf { it.isNotBlank() }
        ?: rootProject.file("local.properties").takeIf { it.exists() }?.let { f ->
            Properties().apply { f.inputStream().use { load(it) } }.getProperty(name)?.takeIf { it.isNotBlank() }
        }

// Clave de Google para las fichas de Google (Places UI Kit). Es opcional: sin ella, la ficha de un
// sitio sigue como siempre, con el botón Reseñas que abre Google Maps. Va en una línea
//   NEONNAV_PLACES_API_KEY=AIza...
// en local.properties o en el gradle.properties de tu usuario (que manda sobre local.properties).
// Nunca en este archivo ni en el gradle.properties del proyecto: esos sí se suben a GitHub.
val placesApiKey: String = localSetting("NEONNAV_PLACES_API_KEY") ?: ""

// Clave de subida a Google Play (sección 9 del LEEME). Vive fuera del proyecto, en
// C:\Users\<tú>\.android\neonnav\subida.properties junto a su subida.jks, o donde diga el ajuste
// NEONNAV_UPLOAD_KEY. Sin ella, la versión normal se firma con la clave de pruebas, como antes: se
// puede instalar a mano, pero Google Play no la acepta.
val uploadKey: Properties? =
    file(localSetting("NEONNAV_UPLOAD_KEY") ?: "${System.getProperty("user.home")}/.android/neonnav/subida.properties")
        .takeIf { it.isFile }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) }; setProperty("dir", f.parentFile.path) } }

// Google Play pide un número de versión más alto en cada subida: es el número de commits, que solo sube.
val commitCount: Int = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }.standardOutput.asText.get().trim().toInt()
}.getOrDefault(1)

android {
    namespace = "com.neonnav"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.neonnav"
        minSdk = 26
        // Android 16: Google Play lo pide a las apps nuevas desde el 31 de agosto de 2026.
        targetSdk = 36
        versionCode = commitCount
        versionName = "1.0.$commitCount"
        buildConfigField("String", "PLACES_API_KEY", "\"${placesApiKey.trim()}\"")
    }

    signingConfigs {
        uploadKey?.let { k ->
            create("upload") {
                storeFile = file(k.getProperty("dir")).resolve(k.getProperty("storeFile"))
                storePassword = k.getProperty("storePassword")
                keyAlias = k.getProperty("keyAlias")
                keyPassword = k.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // La versión de pruebas es otra app, «NeonNav dev» (com.neonnav.dev): así convive en el móvil
            // con la de Google Play sin borrarla ni tocar sus datos.
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = false
            // Con la clave de subida, para Google Play; si no está, con la de pruebas, para instalarla a mano.
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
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
