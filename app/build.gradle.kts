import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val ks = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun sign(prop: String, env: String): String? = ks.getProperty(prop) ?: System.getenv(env)?.takeIf { it.isNotEmpty() }

android {
    namespace = "com.pluskey"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.pluskey"
        minSdk = 31
        targetSdk = 36
        versionCode = providers.gradleProperty("pkVersionCode").get().toInt()
        versionName = providers.gradleProperty("pkVersionName").get()
    }


    // Release signing: keystore.properties (local, never committed) or PK_* environment variables (GitHub Actions).
    // Without either, release builds fall back to the debug key, so anyone can still build it themselves.
    val releaseStore = sign("storeFile", "PK_KEYSTORE")
    signingConfigs {
        if (releaseStore != null && file(releaseStore).exists()) create("release") {
            storeFile = file(releaseStore)
            storePassword = sign("storePassword", "PK_KEYSTORE_PASSWORD")
            keyAlias = sign("keyAlias", "PK_KEY_ALIAS")
            keyPassword = sign("keyPassword", "PK_KEY_PASSWORD")
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}
