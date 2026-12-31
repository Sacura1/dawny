import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.dawny.wallet"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.dawny.wallet"
        minSdk = 28
        targetSdk = 36
        versionCode = 11
        versionName = "0.2.9"
        vectorDrawables { useSupportLibrary = true }
        // The Nym core is built for 64-bit ARM phones and x86_64 (emulators, Chromebooks).
        // Without it the wallet can't connect, so the Play bundle offers the app only to
        // those devices. APK builds do the same through the splits below (this setting and
        // the splits can't be on together).
        if (gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }) {
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }

        // The agent service URL (see backend/README.md). Set `dawny.agentUrl` in
        // local.properties or ~/.gradle/gradle.properties; without it the agent is off.
        val localProps = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        val agentUrl = (findProperty("dawny.agentUrl") as String?) ?: localProps.getProperty("dawny.agentUrl") ?: ""
        buildConfigField("String", "AGENT_URL", "\"${agentUrl.trimEnd('/')}\"")
        // Its ID in BNB Chain's Identity Registry; without one the app skips that check.
        val agentId = (findProperty("dawny.agentId") as String?) ?: localProps.getProperty("dawny.agentId") ?: ""
        buildConfigField("String", "AGENT_ID", "\"${agentId.trim()}\"")
    }

    // Release signing reads keystore.properties (kept out of version control):
    //   storeFile=/path/to/dawny-upload.jks
    //   storePassword=…
    //   keyAlias=dawny-upload
    //   keyPassword=…
    // Without it, release builds fall back to the debug key so they can still be tested.
    val keystoreFile = rootProject.file("keystore.properties")
    val releaseSigning = if (keystoreFile.exists()) {
        val props = Properties().apply { keystoreFile.inputStream().use { load(it) } }
        signingConfigs.create("release") {
            storeFile = file(props.getProperty("storeFile"))
            storePassword = props.getProperty("storePassword")
            keyAlias = props.getProperty("keyAlias")
            keyPassword = props.getProperty("keyPassword")
        }
    } else {
        null
    }

    // Google Play rejects bundles signed with the debug key, so the Play bundle needs the
    // upload key. -Pdawny.allowDebugBundle=true builds one anyway, for local checks only.
    if (releaseSigning == null && findProperty("dawny.allowDebugBundle") != "true") {
        gradle.taskGraph.whenReady {
            if (allTasks.any { it.path == ":app:bundleRelease" }) {
                throw GradleException(
                    "The Play bundle needs your upload key: create keystore.properties in the project " +
                        "root (storeFile, storePassword, keyAlias, keyPassword).",
                )
            }
        }
    }

    buildTypes {
        // Installs next to the real app, so testing never touches a wallet someone uses.
        debug { applicationIdSuffix = ".debug" }
        release {
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // One APK per chip type for sideloading (each carries only its own Nym core), plus the
    // universal APK. The Play Store build is the app bundle, which splits by itself (and
    // can't be built while these splits are on).
    val buildingBundle = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
    splits {
        abi {
            isEnable = !buildingBundle
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.bouncycastle.prov)
    implementation(libs.zxing.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.webkit)

    testImplementation(libs.junit)
}
