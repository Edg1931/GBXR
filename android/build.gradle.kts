// Android XR app. CI installs an Android SDK and assembles a debug APK.
// Public defaults live in gradle.properties (gbxr.backendUrl, gbxr.supabaseUrl,
// gbxr.supabaseAnonKey, gbxr.supabasePublishableKey). A -P flag overrides the
// matching default. CI passes -Pgbxr.backendUrl when the GBXR_BACKEND_URL
// repository variable or the workflow_dispatch backend_url input is set.
// A debug build can also set the backend URL, Supabase URL, and anon key on
// the settings screen. Jetpack XR runtime is 1.0; Compose XR is still rc.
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
        versionCode = 7
        versionName = "0.6.0"
        // Production host. gradle.properties sets the same URL; -Pgbxr.backendUrl
        // overrides it. 10.0.2.2 was emulator-only and is not allowed by the
        // debug cleartext rule. Loopback still works from the debug settings screen.
        buildConfigField("String", "BACKEND_URL", gradleString(gradleProp("gbxr.backendUrl").ifEmpty { "https://gbxr-edg1931-4478s-projects.vercel.app" }))
        buildConfigField("String", "SUPABASE_URL", gradleString(gradleProp("gbxr.supabaseUrl").ifEmpty { "https://evlvtlpsohqdpvwplzlx.supabase.co" }))
        buildConfigField("String", "SUPABASE_ANON_KEY", gradleString(gradleProp("gbxr.supabaseAnonKey")))
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", gradleString(gradleProp("gbxr.supabasePublishableKey")))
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
// Offline fallback for the office project board: the same snapshot the backend serves.
val syncProjects by tasks.registering(Sync::class) {
    from(rootProject.file("backend/src/projects.json"))
    into(layout.buildDirectory.dir("generated/projectAssets"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/projectAssets"))
tasks.named("preBuild") { dependsOn(syncBots, syncProjects) }
