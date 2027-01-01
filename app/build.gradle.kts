plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.personal.tiktokmp3bot"
    compileSdk = 35

    defaultConfig {
        val auddEnv = (System.getenv("AUDD_DEFAULT_TOKEN") ?: "").replace("\"", "")
        buildConfigField("String", "AUDD_DEFAULT_TOKEN", "\"$auddEnv\"")
        val cobaltUrlEnv = (System.getenv("COBALT_API_URL") ?: "").replace("\"", "")
        buildConfigField("String", "COBALT_API_URL", "\"$cobaltUrlEnv\"")
        val cobaltKeyEnv = (System.getenv("COBALT_API_KEY") ?: "").replace("\"", "")
        buildConfigField("String", "COBALT_API_KEY", "\"$cobaltKeyEnv\"")
        applicationId = "com.personal.tiktokmp3bot"
        minSdk = 26
        targetSdk = 35
        versionCode = 20
        versionName = "1.9.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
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
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.android.gms:play-services-tasks:18.2.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
