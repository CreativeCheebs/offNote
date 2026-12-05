import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("androidx.room")
}

room {
    // Room schema export: makes the v1->v2 migration testable and future
    // migrations reviewable against exported history.
    schemaDirectory("$projectDir/schemas")
}

// Release signing: read from signing/keystore.properties (gitignored) so the
// keystore and its passwords never enter version control. Override the path
// with -Poffnote.keystoreProps=<file>. Without a complete signing setup,
// release packaging fails with a clear message; debug builds are unaffected.
// Only key names are ever reported, never values.
val keystorePropsFile = rootProject.file(
    (findProperty("offnote.keystoreProps") as String?) ?: "signing/keystore.properties",
)
val releaseKeystore = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val releaseSigningProblem: String? = run {
    val required = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    val missing = required.filter { releaseKeystore.getProperty(it).isNullOrBlank() }
    when {
        !keystorePropsFile.exists() ->
            "Release signing is not set up: ${keystorePropsFile.name} was not found. " +
                "Create signing/keystore.properties (storeFile, storePassword, keyAlias, keyPassword) " +
                "or pass -Poffnote.keystoreProps=<file>. Debug builds do not need it."
        missing.isNotEmpty() ->
            "Release signing is incomplete: ${keystorePropsFile.name} is missing ${missing.joinToString(", ")}."
        !rootProject.file(releaseKeystore.getProperty("storeFile")).exists() ->
            "Release signing is incomplete: the keystore named by storeFile does not exist."
        else -> null
    }
}

android {
    namespace = "com.offnote.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.offnote.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 17
        versionName = "1.10.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigningProblem == null) {
            create("release") {
                storeFile = rootProject.file(releaseKeystore.getProperty("storeFile"))
                storePassword = releaseKeystore.getProperty("storePassword")
                keyAlias = releaseKeystore.getProperty("keyAlias")
                keyPassword = releaseKeystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseSigningProblem == null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // Ship the APK named with its version: Offnote-1.1.0.apk.
    applicationVariants.all {
        if (buildType.name == "release") {
            outputs.all {
                (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl)
                    .outputFileName = "Offnote-${defaultConfig.versionName}.apk"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":shared-ui"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    // Durable local note store (outbox)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Background retry delivery
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Encrypted on-device config (connections/routing)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // Config is YAML, the same shape as the desktop Offnote config.yaml.
    implementation("org.yaml:snakeyaml:2.2")

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // QR phone login: camera preview + QR decoding.
    val cameraxVersion = "1.3.4"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for JVM tests (the android.jar one is a stub).
    testImplementation("org.json:json:20231013")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

// Fail release packaging (APK or bundle) instead of producing an unsigned or
// wrongly signed build. Task-scoped so configuration, debug builds, unit
// tests and lint still work without the keystore.
tasks.matching { it.name in setOf("packageRelease", "packageReleaseBundle", "signReleaseBundle") }.configureEach {
    doFirst {
        releaseSigningProblem?.let { throw GradleException(it) }
    }
}

// Shared golden vectors (../spec/vectors) for the JVM parity tests. The test
// fails when the directory is missing, so a moved spec can't pass silently.
tasks.withType<Test>().configureEach {
    val specDir = (findProperty("offnote.specDir") as String?)?.let { file(it) }
        ?: rootProject.projectDir.resolve("../spec")
    systemProperty("offnote.spec.dir", specDir.canonicalPath)
}

// Room exports schema JSONs here; MigrationTestHelper reads them as
// instrumentation assets.
android {
    sourceSets["androidTest"].assets.srcDir(files("$projectDir/schemas"))
}
