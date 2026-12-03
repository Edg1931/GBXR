// Android XR app. CI installs an Android SDK and assembles a debug APK.
// Pass -Pgbxr.backendUrl=https://your-server (the GitHub variable GBXR_BACKEND_URL).
// Optional: -Pgbxr.supabaseUrl and -Pgbxr.supabaseAnonKey. A debug build can
// also set these on the settings screen. Jetpack XR runtime is 1.0; Compose XR is still rc.
plugins {
    id("com.android.application") version "8.13.2"
    kotlin("android") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
}

fun gradleProp(name: String): String = (findProperty(name) as String?)?.trim().orEmpty()

/** A Java string literal. Concatenation keeps Gradle from interpolating `$` in the URL. */
fun gradleString(value: String): String {
    val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "").replace("\r", "")
    return "\"" + escaped + "\""
}

android {
    namespace = "com.gbxr.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.gbxr.app"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // Loopback is the adb-reverse default. CI overrides it with -Pgbxr.backendUrl.
        // 10.0.2.2 was emulator-only and is not allowed by the debug cleartext rule.
        buildConfigField("String", "BACKEND_URL", gradleString(gradleProp("gbxr.backendUrl").ifEmpty { "http://127.0.0.1:8787" }))
        buildConfigField("String", "SUPABASE_URL", gradleString(gradleProp("gbxr.supabaseUrl")))
        buildConfigField("String", "SUPABASE_ANON_KEY", gradleString(gradleProp("gbxr.supabaseAnonKey")))
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":core"))

    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")

    implementation("androidx.camera:camera-camera2:1.5.1")
    implementation("androidx.camera:camera-lifecycle:1.5.1")

    // Jetpack XR runtime 1.0. Compose XR is still a release candidate.
    implementation("androidx.xr.runtime:runtime:1.0.0")
    implementation("androidx.xr.scenecore:scenecore:1.0.0")
    implementation("androidx.xr.arcore:arcore:1.0.0")
    implementation("androidx.xr.compose:compose:1.0.0-rc01")
}

// Ship the shared bot profiles (repo-level bots folder) inside the APK as assets/bots.
val syncBots by tasks.registering(Sync::class) {
    from(rootProject.file("bots"))
    into(layout.buildDirectory.dir("generated/botAssets/bots"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/botAssets"))
tasks.named("preBuild") { dependsOn(syncBots) }
