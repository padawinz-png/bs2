import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Updates only install over the old app if every build is signed with the same key.
// Point signing.storeFile in local.properties at the project's keystore (kept out of git).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val sharedKeystore: File? = localProps.getProperty("signing.storeFile")?.let { File(it) }?.takeIf { it.exists() }

android {
    namespace = "com.browserscrape.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.browserscrape.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 73
        versionName = "0.51.0"
        // Where the app looks for updates: update.json plus the APKs, on the repo's "updates" branch.
        // The repo must be public, since the app can't sign in to GitHub.
        buildConfigField("String", "UPDATE_BASE_URL", "\"https://raw.githubusercontent.com/padawinz-png/bs2/updates/\"")
    }

    buildFeatures { buildConfig = true }

    signingConfigs {
        getByName("debug") {
            if (sharedKeystore != null) {
                storeFile = sharedKeystore
                storePassword = localProps.getProperty("signing.storePassword", "android")
                keyAlias = localProps.getProperty("signing.keyAlias", "androiddebugkey")
                keyPassword = localProps.getProperty("signing.keyPassword", "android")
            }
        }
    }

    // Two editions are still built so installed copies of either keep receiving updates.
    // They are now identical: the app no longer hooks into Chrome or the rest of the phone.
    flavorDimensions += "edition"
    productFlavors {
        create("full") {
            dimension = "edition"
            buildConfigField("String", "EDITION", "\"full\"")
        }
        create("lite") {
            dimension = "edition"
            buildConfigField("String", "EDITION", "\"lite\"")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.webkit:webkit:1.14.0")
    testImplementation("junit:junit:4.13.2")
}
