plugins {
    id("com.android.application")
}

android {
    namespace = "com.keyline"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.keyline"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The simulator is built with the unit tests, and never goes into the app.
    sourceSets["test"].kotlin.directories.add("../tools")

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// The simulated typist: ./gradlew -q simulate --args="app/src/main/assets/words.txt 0.4 3000"
tasks.register<JavaExec>("simulate") {
    val tests = tasks.named<Test>("testDebugUnitTest")
    dependsOn("compileDebugUnitTestSources")
    classpath = files(tests.map { it.classpath })
    mainClass = "SimulateKt"
    workingDir = rootDir
}
