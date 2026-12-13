plugins {
    id("com.android.application")
}

android {
    namespace = "app.hausrunde"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.hausrunde"
        minSdk = 33
        targetSdk = 36
        // Release-Builds (GitHub Actions) setzen -PhomeloopVersion=1.2.3 aus dem Git-Tag
        val ver = (findProperty("homeloopVersion") as String?) ?: "0.1.0"
        val parts = ver.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 } + listOf(0, 0, 0)
        versionCode = maxOf(1, parts[0] * 10000 + parts[1] * 100 + parts[2])
        versionName = ver
    }
    // Signatur nur, wenn der Keystore über Umgebungsvariablen kommt (CI); lokal bleibt release unsigniert
    val ksFile = System.getenv("HOMELOOP_KEYSTORE")
    if (ksFile != null) {
        signingConfigs {
            create("release") {
                storeFile = file(ksFile)
                storePassword = System.getenv("HOMELOOP_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("HOMELOOP_KEY_ALIAS")
                keyPassword = System.getenv("HOMELOOP_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (ksFile != null) signingConfig = signingConfigs.getByName("release")
        }
        // nicht debugbar: ART läuft sonst deutlich langsamer (Weltaufbau einer 80-km-Runde 98 s statt 23 s);
        // Log über logcat (Tag Hausrunde) statt run-as
        debug { isDebuggable = false }
    }
}
