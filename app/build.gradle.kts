plugins {
    id("com.android.application")
}

android {
    namespace = "com.panthercode.tether"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }   // lo pide la librería de Tor
    }

    defaultConfig {
        applicationId = "com.panthercode.tether"
        minSdk = 24          // lo mínimo que admite la librería de Tor
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Clave de PRUEBAS, a la vista en el repo: así una versión se instala encima de la otra.
        // Antes de repartir la app hay que cambiarla por una privada.
        getByName("debug") {
            storeFile = file("pruebas.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Un APK por tipo de procesador: cada móvil descarga solo su copia de Tor.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }
    packaging {
        jniLibs.useLegacyPackaging = true   // comprime libtor.so dentro del APK
        resources.excludes += setOf("META-INF/**", "kotlin/**", "DebugProbesKt.bin")
    }
    sourceSets {
        getByName("test").kotlin.srcDir("src/compartido/java")
        getByName("androidTest").kotlin.srcDir("src/compartido/java")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    lint { abortOnError = false }
}

dependencies {
    implementation("info.guardianproject:tor-android:0.4.9.18.1")
    implementation("info.guardianproject:jtorctl:0.4.5.7")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
