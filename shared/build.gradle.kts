import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Code the Android app uses, kept apart from the Android UI so it can be tested on the JVM.
// the Kotlin plugin is already on the build classpath (buildSrc), so it is applied without a version
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    alias(libs.plugins.ksp)
}

kotlin {
    jvm { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

    sourceSets {
        commonMain.dependencies {
            api(libs.coroutines.core)
            api(libs.ktor.client.core)
            implementation(libs.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
            implementation(libs.coroutines.test)
        }
        jvmMain.dependencies {
            api(libs.newpipe)
            api(libs.okhttp)
            api(libs.room.runtime)
            // org.json is built into Android, so it must not ship in the app; JVM tests add it themselves
            compileOnly("org.json:json:20240303")
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(libs.coroutines.test)
            implementation(libs.okhttp.mockwebserver)
            implementation("androidx.sqlite:sqlite-bundled:2.5.2")
            implementation("org.json:json:20240303")
        }
    }
}

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies { add("kspJvm", libs.room.compiler) }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }
