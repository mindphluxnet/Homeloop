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
        versionCode = 1
        versionName = "0.1"
    }
    buildTypes {
        release { isMinifyEnabled = false }
        // nicht debugbar: ART läuft sonst deutlich langsamer (Weltaufbau einer 80-km-Runde 98 s statt 23 s);
        // Log über logcat (Tag Hausrunde) statt run-as
        debug { isDebuggable = false }
    }
}
