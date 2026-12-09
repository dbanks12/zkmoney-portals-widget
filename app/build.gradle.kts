plugins {
    id("com.android.application")
}

// A release signs with the key in these variables when they are set, as in CI. Otherwise it uses the debug key.
val releaseKeystore = System.getenv("RELEASE_KEYSTORE")?.takeIf { it.isNotBlank() }

android {
    namespace = "zkportals.widget"
    compileSdk = 37

    defaultConfig {
        applicationId = "zkportals.widget"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("code").getOrElse("1").toInt()
        versionName = providers.gradleProperty("name").getOrElse("dev")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.work:work-runtime:2.12.0")
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub on the JVM. The tests use the real library.
    testImplementation("org.json:json:20260814")
}
