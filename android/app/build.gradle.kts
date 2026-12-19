plugins {
    id("com.android.application")
}

dependencies {
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

android {
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    namespace = "com.compasslink3d"
    compileSdk {
        // Android Studio SDK Manager package: platforms;android-37.0.
        version = release(37) { minorApiLevel = 0 }
    }
    buildToolsVersion = "37.0.0"

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // Installable performance checks with release optimizations, without a production key.
        create("optimized") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    defaultConfig {
        applicationId = "com.compasslink3d"
        minSdk = 26
        // Runtime behavior upgrades are separate from the build-tool migration.
        targetSdk = 35
        versionCode = 10
        versionName = "1.1.0"
    }
}
