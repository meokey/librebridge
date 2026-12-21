import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing is injected by CI from GitHub Actions secrets, or by a
// local keystore.properties (never committed). Without either, the release
// build is unsigned and only useful for local checks.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
fun signingValue(name: String): String? =
    System.getenv(name) ?: keystoreProps.getProperty(name)

android {
    // Package name is fixed forever: changing it makes Health Connect see a
    // second writer and duplicates every record. Same for the signing key.
    namespace = "io.github.meokey.librebridge"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.meokey.librebridge"
        minSdk = 26
        targetSdk = 37
        versionCode = 19
        versionName = "0.4.10"
    }

    signingConfigs {
        create("release") {
            val storeFilePath = signingValue("KEYSTORE_FILE")
            if (storeFilePath != null) {
                storeFile = file(storeFilePath)
                storePassword = signingValue("KEYSTORE_PASSWORD")
                keyAlias = signingValue("KEY_ALIAS")
                keyPassword = signingValue("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true // R8 (v0.4.9); consumer rules cover WorkManager/HC
            // Unsigned when no keystore is injected (CI); signed locally
            // for releases. Assigning an empty signing config fails
            // validateSigningRelease.
            if (signingValue("KEYSTORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    // org.json ships with Android; compileOnly for the app, real jar for
    // JVM unit tests of the payload pipeline.
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
