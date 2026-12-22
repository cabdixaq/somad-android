plugins {
    id("com.android.library") version "8.7.3"
    kotlin("android") version "2.1.0"
    `maven-publish`
}

/** JitPack sets VERSION to the git tag (e.g. v1.0.0); local builds use the default. */
val sdkVersion: String = System.getenv("VERSION")?.takeIf { it.isNotBlank() } ?: "1.0.0"

android {
    namespace = "so.somad.sdk"
    compileSdk = 35
    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

kotlin { jvmToolchain(17) }

// One small dependency: androidx.startup, so SomAd starts from the manifest key with no code.
// HTTP via HttpURLConnection, JSON via org.json (both in the Android SDK).
dependencies {
    implementation("androidx.startup:startup-runtime:1.2.0")
}

// JitPack: implementation("com.github.cabdixaq:somad-android:<tag>")
publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.github.cabdixaq"
            artifactId = "somad-android"
            version = sdkVersion
            afterEvaluate { from(components["release"]) }
        }
    }
}
