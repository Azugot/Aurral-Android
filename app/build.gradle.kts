plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = providers.environmentVariable("AURRAL_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("AURRAL_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("AURRAL_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("AURRAL_KEY_PASSWORD").orNull

android {
    namespace = "dev.aurral.android"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.aurral.android"
        manifestPlaceholders["appLabel"] = "Aurral"
        minSdk = 26
        targetSdk = 35
        versionCode = 39
        versionName = "0.24.2-dev"
    }
    signingConfigs {
        create("release") {
            if (releaseKeystorePath != null) storeFile = file(releaseKeystorePath)
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }
    buildTypes {
        if (providers.gradleProperty("jamTest").isPresent) getByName("debug") {
            manifestPlaceholders["appLabel"] = "Aurral Jam"
            applicationIdSuffix = ".jamtest"
            versionNameSuffix = "-jam1"
        }
        getByName("release") { signingConfig = signingConfigs.getByName("release") }
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric installs Conscrypt, which reads the peer address during mutual TLS.
            it.jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED")
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            it.maxHeapSize = "1200m"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("org.jflac:jflac-codec:1.5.2") { isTransitive = false }
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-session:1.6.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.6.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation("org.json:json:20240303")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
