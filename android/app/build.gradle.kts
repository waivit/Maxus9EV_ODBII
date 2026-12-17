import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing data lives outside git. Without it, only debug builds are possible.
val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.maxus9.dash"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.maxus9.dash"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "0.8.0"
    }
    signingConfigs {
        if (signing.containsKey("storeFile")) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    if (project.hasProperty("dashReview")) {
        testImplementation("org.robolectric:robolectric:4.14.1")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")     // android.jar only has stubs of it
}

// Opt in so the regular JVM suite and the APK require no extra dependencies.
if (project.hasProperty("dashReview")) {
    android.sourceSets["test"].java.srcDir("src/review/kotlin")
    if (project.hasProperty("dashCompare")) {
        android.sourceSets["test"].java.srcDirs("src/perf/kotlin", "build/reference")
    }
    android.testOptions.unitTests.isIncludeAndroidResources = true
    tasks.withType<Test>().configureEach {
        systemProperty("review.dir", layout.buildDirectory.dir("review/" + project.property("dashReview")).get().asFile)
        if (project.hasProperty("dashCompare")) {
            maxHeapSize = "640m"
            jvmArgs("-XX:ActiveProcessorCount=2", "-XX:+UseSerialGC")
            systemProperty("dash.rounds", project.property("dashCompare").toString())
        }
    }
}
