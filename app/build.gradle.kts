plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.hearth"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.hearth"
        minSdk = 28
        targetSdk = 37
        // The version is the one in VERSION (1.1.0); the code counts up with it (10100).
        val version = rootProject.file("VERSION").readText().trim()
        versionName = version
        versionCode = version.split('.').map(String::toInt).let { (a, b, c) -> a * 10000 + b * 100 + c }
    }

    // Releases are signed with Hearth's own key, so each new version installs over
    // the last. The release workflow writes it from the HEARTH_KEYSTORE secret;
    // without it (a build on your own computer) the debug key is used instead.
    val keystore = System.getenv("HEARTH_KEYSTORE_FILE")?.let(::file)?.takeIf { it.exists() }
    signingConfigs {
        if (keystore != null) create("hearth") {
            storeFile = keystore
            storePassword = System.getenv("HEARTH_KEYSTORE_PASSWORD")
            keyAlias = "hearth"
            keyPassword = System.getenv("HEARTH_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            // Shrunk, and signed so it can be installed directly (the download page offers this APK).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (keystore != null) "hearth" else "debug")
            // Phones are ARM; the x86 builds of the text-recognition library are for emulators only.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Screenshots (ScreenshotTest) are written to app/build/screenshots when this is set.
            test.systemProperty("roborazzi.test.record", "true")
            System.getenv("HEARTH_TEST_URL")?.let { test.environment("HEARTH_TEST_URL", it) }
        }
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/INDEX.LIST",
                "/META-INF/*.kotlin_module",
                "/META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.mlkit.text.recognition)
    // Scans the code PiDash shows on the TV; Google Play services shows the camera, so no permission is needed.
    implementation(libs.play.services.code.scanner)
    // The shopping list on the home screen.
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)

    // The app updating itself in the background, at home.
    implementation(libs.androidx.work.runtime)

    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
