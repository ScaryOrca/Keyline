plugins {
    id("com.android.application")
}

/** The app's version, as major.minor or major.minor.patch: the one place to change it. */
val appVersion = "0.4"

/** The release key, if there is one to sign with (see docs/releasing.md). */
val keystore: String? = System.getenv("KEYLINE_KEYSTORE")

android {
    namespace = "com.keyline"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.keyline"
        minSdk = 26
        targetSdk = 36
        // 1.2.3 is 10203: Android only updates to a higher number.
        versionCode = appVersion.split('.').map { it.toInt() }
            .let { it[0] * 10_000 + it[1] * 100 + (it.getOrNull(2) ?: 0) }
        versionName = appVersion
    }

    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("KEYLINE_KEYSTORE_PASSWORD")
            keyAlias = "keyline"
            keyPassword = storePassword
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") // without a key, the APK is unsigned
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    lint {
        disable += "UseRequiresApi" // it is in an AndroidX library; @TargetApi does as well
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The simulator is built with the unit tests, and never goes into the app.
    sourceSets["test"].kotlin.directories.add("../tools")

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true // for the tests that run the keyboard
    }
}

dependencies {
    implementation("androidx.autofill:autofill:1.3.0") // how password managers are told what entries should look like
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1") // runs the keyboard in tests, without a phone
}

tasks.register("printVersion") {
    val version = appVersion
    doLast { println(version) }
}

// The simulated typist: ./gradlew -q simulate --args="app/src/main/assets/words.txt 0.4 3000"
tasks.register<JavaExec>("simulate") {
    val tests = tasks.named<Test>("testDebugUnitTest")
    dependsOn("compileDebugUnitTestSources")
    classpath = files(tests.map { it.classpath })
    mainClass = "SimulateKt"
    workingDir = rootDir
}
