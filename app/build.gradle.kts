import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.pluskey"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.pluskey"
        minSdk = 31
        targetSdk = 36
        // One version for the phone and watch apps (gradle.properties), so the phone knows which watch build it carries.
        versionCode = providers.gradleProperty("pkVersionCode").get().toInt()
        versionName = providers.gradleProperty("pkVersionName").get()
        buildConfigField("long", "WATCH_VERSION", providers.gradleProperty("pkVersionCode").get() + "L")
    }

    // The bundled watch app is read as a file, so keep it uncompressed.
    androidResources { noCompress += "apk" }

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
            // Signed with the debug key so it can be sideloaded straight away.
            signingConfig = signingConfigs.getByName("debug")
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
    implementation(project(":watchmodel"))
    testImplementation("junit:junit:4.13.2")
}

// The phone app carries the matching watch app, so it can update the watch over the Wearable link.
val watchAssets = layout.buildDirectory.dir("generated/watchAssets")
val copyWatchApk = tasks.register<Copy>("copyWatchApk") {
    dependsOn(":wear:assembleRelease")
    from(project(":wear").layout.buildDirectory.file("outputs/apk/release/wear-release.apk"))
    into(watchAssets)
    rename { "watch.apk" }
}
android.sourceSets["main"].assets.srcDir(watchAssets)
tasks.named("preBuild") { dependsOn(copyWatchApk) }
