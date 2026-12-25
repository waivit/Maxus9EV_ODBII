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

// The owner's AdMob IDs live outside git too. Without them, and in every debug
// build, Google's official test IDs are used, so forks never touch a real account.
val ads = Properties().apply {
    val f = rootProject.file("ads.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val testAppId = "ca-app-pub-3940256099942544~3347511713"
val testParked = "ca-app-pub-3940256099942544/9214589741"      // adaptive banner
val testMoving = "ca-app-pub-3940256099942544/6300978111"      // fixed 320x50 banner
fun quoted(v: String) = "\"" + v + "\""

android {
    namespace = "app.maxus9.dash"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.maxus9.dash"
        minSdk = 26
        targetSdk = 36
        versionCode = 35
        versionName = "0.26.0"
    }
    // github: APK on GitHub releases, installs its own updates (src/github).
    // play: AAB for Google Play, no updater and no install permissions (src/play).
    // Same applicationId and key, so either one updates the other.
    flavorDimensions += "store"
    productFlavors {
        create("github") { dimension = "store" }
        create("play") { dimension = "store" }
    }
    signingConfigs {
        if (signing.containsKey("storeFile")) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        debug {
            manifestPlaceholders["admobAppId"] = testAppId
            buildConfigField("String", "AD_PARKED", quoted(testParked))
            buildConfigField("String", "AD_MOVING", quoted(testMoving))
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
            manifestPlaceholders["admobAppId"] = ads.getProperty("appId", testAppId)
            buildConfigField("String", "AD_PARKED", quoted(ads.getProperty("parkedUnit", testParked)))
            buildConfigField("String", "AD_MOVING", quoted(ads.getProperty("movingUnit", testMoving)))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // The only outside libraries: Google's banner ads, the consent form (EEA/UK),
    // Google Play Billing for "Remove ads", the Android for Cars App Library (Android Auto,
    // 0.26.0) and, in the Play build, Play's update check.
    implementation("com.google.android.gms:play-services-ads:25.6.0")
    implementation("com.google.android.ump:user-messaging-platform:4.0.0")
    implementation("com.android.billingclient:billing:9.2.1")
    implementation("androidx.car.app:app:1.8.0")
    // Play build only: Play tells the app that a new version is on the store.
    "playImplementation"("com.google.android.play:app-update:2.1.0")
    if (project.hasProperty("dashReview")) {
        testImplementation("org.robolectric:robolectric:4.14.1")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")     // android.jar only has stubs of it
}

// Opt in so the regular JVM suite and the APK require no extra dependencies.
if (project.hasProperty("dashReview")) {
    android.sourceSets["test"].java.srcDir("src/review/kotlin")
    android.testOptions.unitTests.isIncludeAndroidResources = true
    tasks.withType<Test>().configureEach {
        systemProperty("review.dir", layout.buildDirectory.dir("review/" + project.property("dashReview")).get().asFile)
    }
}
