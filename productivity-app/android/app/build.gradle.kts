import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
}

// Build-time configuration. The Clerk *publishable* key is public by design;
// secret keys never belong in the app. Values come from (in order) Gradle
// properties (-P or ~/.gradle/gradle.properties) or environment variables.
fun config(name: String, env: String, default: String): String =
    (findProperty(name) as String?) ?: System.getenv(env) ?: default

val apiBaseUrl = config("ascend.apiBaseUrl", "ASCEND_API_BASE_URL", "http://10.0.2.2:8080/")
val clerkPublishableKey = config("ascend.clerkPublishableKey", "ASCEND_CLERK_PUBLISHABLE_KEY", "")

// Publishable key of the Ascend Clerk *development* instance. Debug builds use it
// unless another key is given; release builds must set their own (production) key.
val clerkDevPublishableKey = "pk_test_ZnJlZS1kcmFnb24tNjg1Ny5jbGVyay5hY2NvdW50cy5kZXYk"

val signing = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "app.ascend"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.ascend"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        // Served by the API (backend/src/public/pages.ts); also the URLs to give Play Console.
        buildConfigField("String", "PRIVACY_POLICY_URL", "\"${apiBaseUrl.trimEnd('/')}/privacy\"")
        buildConfigField("String", "ACCOUNT_DELETION_URL", "\"${apiBaseUrl.trimEnd('/')}/delete-account\"")
        buildConfigField("String", "CLERK_PUBLISHABLE_KEY", "\"$clerkPublishableKey\"")
    }

    signingConfigs {
        if (signing.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "CLERK_PUBLISHABLE_KEY", "\"${clerkPublishableKey.ifEmpty { clerkDevPublishableKey }}\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // ./gradlew testDebugUnitTest -Pascend.screenshots writes PNGs to app/build/screenshots.
            if (project.hasProperty("ascend.screenshots")) {
                test.systemProperty("ascend.screenshots", layout.buildDirectory.dir("screenshots").get().asFile.absolutePath)
            }
            // Live end-to-end run against a real backend and Clerk test user (see docs/TESTING.md):
            // -Pascend.e2e=<path to a properties file outside the repo>. Skipped otherwise.
            (project.findProperty("ascend.e2e") as String?)?.let { test.systemProperty("ascend.e2e", it) }
            // With -Pascend.e2e.server=<url> as well, the run replays a test build installed on a phone:
            // the built-in address can't be reached, so the server address is entered in the app.
            (project.findProperty("ascend.e2e.server") as String?)?.let { test.systemProperty("ascend.e2e.server", it) }
        }
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    // About Ascend screen: React Native + Expo modules, published by ascend-expo/scripts/build-android.sh.
    implementation(libs.ascend.expo)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.window.size)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.navigation.suite)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.androidx.compiler)
    implementation(libs.kotlinx.serialization.json)
    // Google Play Billing: monthly and yearly Premium. Purchases are verified by the API.
    implementation(libs.play.billing)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.clerk.api)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}

// A release that can't reach its API or sign anyone in is worse than no build: stop early and say why.
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    // Copied into locals so the configuration cache doesn't capture the build script.
    val releaseApiBaseUrl = apiBaseUrl
    val releaseClerkKey = clerkPublishableKey
    doFirst {
        if (!releaseApiBaseUrl.startsWith("https://")) {
            throw GradleException("Release builds need an HTTPS API: set ascend.apiBaseUrl or ASCEND_API_BASE_URL (now: $releaseApiBaseUrl).")
        }
        if (releaseClerkKey.isEmpty()) {
            throw GradleException("Release builds need a Clerk publishable key: set ascend.clerkPublishableKey or ASCEND_CLERK_PUBLISHABLE_KEY.")
        }
    }
}

