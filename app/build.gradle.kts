import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.abadanvpn.x28manager"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.abadanvpn.x28manager"
        minSdk = 26
        targetSdk = 34
        versionCode = 31
        versionName = "0.8.0"
    }

    signingConfigs {
        create("release") {
            // Configure only when the properties are complete; an
            // incomplete keystore.properties must not break debug/test
            // configuration. Release packaging is guarded below.
            val propsFile = rootProject.file("../signing/keystore.properties")
            if (propsFile.exists()) {
                val props = Properties()
                propsFile.inputStream().use { props.load(it) }
                val storePath = props.getProperty("storeFile")
                val complete = listOf(
                    "storeFile", "storePassword", "keyAlias", "keyPassword"
                ).all { !props.getProperty(it).isNullOrBlank() } &&
                    storePath != null && rootProject.file(storePath).exists()
                if (complete) {
                    storeFile = rootProject.file(storePath)
                    storePassword = props.getProperty("storePassword")
                    keyAlias = props.getProperty("keyAlias")
                    keyPassword = props.getProperty("keyPassword")
                }
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.all {
            it.jvmArgs("-Djava.net.preferIPv4Stack=true")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.02"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20090211")
}

// A release build must never silently fall back to an unsigned/debug-signed
// APK: updates would not install over the published app. Fail loudly when
// a release assemble/bundle is requested without complete signing config.
val releaseTaskRequested = gradle.startParameter.taskNames.any { task ->
    val name = task.substringAfterLast(':').lowercase()
    // Plain assemble/bundle also build the release variant.
    name == "assemble" || name == "bundle" ||
        name.contains("assemblerelease") || name.contains("bundlerelease") ||
        name.contains("packagerelease") || name.contains("installrelease")
}
if (releaseTaskRequested) {
    val propsFile = rootProject.file("../signing/keystore.properties")
    val props = Properties()
    if (propsFile.exists()) {
        propsFile.inputStream().use { props.load(it) }
    }
    val missing = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
        .filter { props.getProperty(it).isNullOrBlank() }
    val storeFilePath = props.getProperty("storeFile")
    if (missing.isNotEmpty() || storeFilePath == null ||
        !rootProject.file(storeFilePath).exists()
    ) {
        throw GradleException(
            "Release signing is not configured: ../signing/keystore.properties " +
                "is missing or incomplete (missing: " +
                (if (missing.isEmpty()) "storeFile on disk" else missing.joinToString()) +
                "). Refusing to build an unsigned release."
        )
    }
}
