import com.android.build.api.instrumentation.FramesComputationMode
import com.android.build.api.instrumentation.InstrumentationScope
import java.util.Properties

plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// release key lives outside the project (~/keys); without it, release builds fall back to the debug key
val keyProps = Properties().apply {
    file(System.getProperty("user.home") + "/keys/muvyn-keystore.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
}

android {
    namespace = "com.volvasight.muvyn"
    compileSdk = 36
    defaultConfig {
        applicationId = "id.volvasight.muvyn"
        minSdk = 24
        targetSdk = 36
        versionCode = 11
        versionName = "0.1.10"
        // shown under Settings > About, so it is clear when the YouTube reader is due an update
        buildConfigField("String", "NEWPIPE_VERSION", "\"${libs.versions.newpipe.get()}\"")
        // fanart.tv's key for this app (public on purpose: it only reads public logos); empty = listeners bring their own
        buildConfigField("String", "FANART_PROJECT_KEY", "\"${providers.gradleProperty("fanartProjectKey").getOrElse("")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (keyProps.isNotEmpty()) create("release") {
            storeFile = file(keyProps.getProperty("storeFile"))
            keyProps.getProperty("storeType")?.let { storeType = it }
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests { isReturnDefaultValues = true; isIncludeAndroidResources = true; all {
        it.systemProperty("live", project.findProperty("live")?.toString() ?: "")
        // the tests expect English numbers and dates ("1,536 kbps"); without this they fail on a computer set to another language
        it.systemProperty("user.language", "en"); it.systemProperty("user.country", "US")
    } } }
    // lint errors that were already there when CI started checking are listed in lint-baseline.xml; only new ones fail
    lint { baseline = file("lint-baseline.xml") }
}

androidComponents {
    onVariants { v ->
        v.instrumentation.transformClassesWith(OldAndroidCompat::class.java, InstrumentationScope.ALL) {}
        v.instrumentation.setAsmFramesComputationMode(FramesComputationMode.COPY_FRAMES)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.core.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.work.runtime)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.session)
    implementation(libs.media3.okhttp)
    implementation(libs.okhttp)
    implementation(libs.newpipe)
    implementation(libs.androidsvg)
    implementation(project(":shared"))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(libs.coroutines.android)
    implementation(libs.haze)
    // drag to change a playlist's order, with the list scrolling near the edges
    implementation(libs.reorderable)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.work.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.coroutines.test)
    debugImplementation(libs.compose.ui.test.manifest)
}

