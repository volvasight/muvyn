import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The desktop app: a Compose window on top of :shared, playing through mpv.
plugins {
    id("org.jetbrains.kotlin.jvm")
    alias(libs.plugins.kotlin.compose)
    id("org.jetbrains.compose")
}

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

// each package carries only its own OS's voice files: the build runs on that OS (CI builds the MSI on Windows, the dmg on a Mac)
val hostOs = System.getProperty("os.name").lowercase().let { when { "win" in it -> "win"; "mac" in it -> "mac"; else -> "linux" } }
// opus-java-natives packs every OS's libopus in one jar: this keeps the one this OS needs
val opusAll: Configuration by configurations.creating { isTransitive = false }
val opusHere = tasks.register<Jar>("opusHere") {
    archiveFileName = "opus-java-natives-$hostOs.jar"
    destinationDirectory = layout.buildDirectory.dir("opus")
    from({ zipTree(opusAll.singleFile) }) { include("natives/" + mapOf("win" to "win32-x86-64", "mac" to "darwin", "linux" to "linux-x86-64").getValue(hostOs) + "/**") }
}

dependencies {
    opusAll("club.minnced:opus-java-natives:1.1.1")
    runtimeOnly(files(opusHere))
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.haze)
    // drag to reorder a playlist and the queue, the same library as the phone
    implementation(libs.reorderable)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    // Android has org.json built in; a desktop JVM needs it and SQLite brought along
    implementation("org.json:json:20240303")
    implementation("androidx.sqlite:sqlite-bundled:2.5.2")
    // media keys and the desktop's player widget: MPRIS over D-Bus
    implementation("com.github.hypfvieh:dbus-java-core:5.2.2")
    implementation("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2")
    // the Discord bot on Windows: a named pipe for mpv's raw sound (JDA brings an older JNA; this one wins)
    implementation("net.java.dev.jna:jna:5.19.1")
    // the Discord bot, and Discord's voice encryption (JDAVE is built for Java 25, so the app reaches it by name only)
    implementation("net.dv8tion:JDA:6.7.0") { exclude(group = "club.minnced", module = "opus-java-natives") }
    // JDA is built on okhttp 5, the shared code on 4: the desktop takes 5 for both (it reads 4's calls), so one is packed
    constraints { implementation("com.squareup.okhttp3:okhttp:5.5.0") }
    runtimeOnly("club.minnced:jdave-api:0.1.8")
    runtimeOnly("club.minnced:jdave-native-" + mapOf("win" to "win-x86-64", "mac" to "darwin", "linux" to "linux-x86-64").getValue(hostOs) + ":0.1.8")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.16")

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    // clicking through a page in a test
    testImplementation(compose.desktop.uiTestJUnit4)
}

// Gradle and Kotlin stay on the computer's JDK; the app itself, its tests and the bundled runtime are Java 25, which the
// Discord bot's voice encryption (JDAVE) needs
val java25 = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25); vendor = JvmVendorSpec.AZUL }
tasks.withType<Test>().configureEach { javaLauncher = java25 }
// the voice encryption check needs a JVM where Skia isn't loaded yet, so it runs in its own, after the rest
val voiceTest = tasks.register<Test>("voiceTest") {
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter.includeTestsMatching("*DaveSmokeTest")
}
tasks.test {
    filter.excludeTestsMatching("*DaveSmokeTest")
    finalizedBy(voiceTest)
}
// the code is compiled for 17 but runs on 25, so libraries built for 25 (JDAVE) may be on the runtime classpath
configurations.matching { it.name == "runtimeClasspath" || it.name == "testRuntimeClasspath" }.configureEach {
    attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 25)
}

compose.desktop {
    application {
        mainClass = "com.volvasight.muvyn.desktop.MainKt"
        javaHome = java25.get().metadata.installationPath.asFile.path
        // JDAVE calls native code through Java's foreign function API
        jvmArgs += "--enable-native-access=ALL-UNNAMED"
        // the release build drops library code the app never uses (about 20 MB less); to turn it off: isEnabled.set(false)
        buildTypes.release.proguard {
            configurationFiles.from(project.file("proguard-rules.pro"))
            // 7.7 (Compose's default) can't read Java 25's own classes
            version.set("7.10.0")
            obfuscate.set(false)
        }
        nativeDistributions {
            // an app folder with its own Java inside; packaging/build-appimage.sh turns it into one AppImage file
            packageName = "muvyn"
            // the Windows installer and the macOS disk image; Linux is packed by packaging/build-appimage.sh from createDistributable
            targetFormats(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi, org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg)
            packageVersion = "1.8.0"
            // only what the app needs (from suggestRuntimeModules); jdk.crypto.ec keeps the HTTPS connections working
            modules("java.instrument", "java.net.http", "jdk.dynalink", "jdk.httpserver", "jdk.security.auth", "jdk.unsupported", "jdk.crypto.ec")
            // files that travel inside the installed app: mpv, ffmpeg and ffprobe, put in app-resources/windows (and app-resources/macos)
            // by the build recipe (.github/workflows/windows.yml and macos.yml) before packaging; nothing in the repo
            appResourcesRootDir.set(project.layout.projectDirectory.dir("app-resources"))
            linux { iconFile.set(project.file("packaging/muvyn.png")); appCategory = "AudioVideo" }
            windows {
                iconFile.set(project.file("packaging/muvyn.ico"))
                menuGroup = "MUVYN"; shortcut = true; perUserInstall = true; dirChooser = true
                upgradeUuid = "6e0f4f0e-3f0c-4a54-9a8b-7a1f2c5d9b31"
            }
            // no Apple developer account: the app is signed only by itself, so the first start needs "Open Anyway" in Privacy & Security
            macOS {
                iconFile.set(project.file("packaging/muvyn.icns"))
                packageName = "MUVYN"; dockName = "MUVYN"
                bundleID = "id.volvasight.muvyn.desktop"
                appCategory = "public.app-category.music"
                minimumSystemVersion = "12.0"
            }
        }
    }
}

// the copy into the app drops the "may run" mark from mpv, ffmpeg and ffprobe, which macOS then refuses to start; the disk
// image is made from this app folder, so putting the mark back here covers both
tasks.matching { it.name == "createDistributable" }.configureEach {
    doLast {
        outputs.files.asFileTree.matching { include("**/resources/mpv", "**/resources/ffmpeg", "**/resources/ffprobe") }.forEach { it.setExecutable(true, false) }
    }
}
