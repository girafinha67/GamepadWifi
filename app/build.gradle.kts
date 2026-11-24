plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gamepadwifi"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.gamepadwifi"
        minSdk = 26
        // 33: evita a exigência de "tipo" de serviço em primeiro plano do Android 14
        targetSdk = 33
        versionCode = 3
        versionName = "1.1.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
        }
    }
}

dependencies {
    // Cliente ADB em Kotlin: o receptor usa para iniciar o servidor de entrada com permissão de "shell"
    implementation("dev.mobile:dadb:1.2.10")
}
