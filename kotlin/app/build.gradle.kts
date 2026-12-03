plugins { id("com.android.application") }

dependencies {
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
}

android {
    namespace = "com.widgets.gallery"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.widgets.gallery"
        minSdk = 28
        targetSdk = 36
        versionCode = 8
        versionName = "0.1.1"
    }
    buildTypes {
        debug {
            if (providers.gradleProperty("widgetsEmulatorQa").orNull == "true") {
                applicationIdSuffix = ".qa"
            }
        }
    }
    sourceSets["main"].assets.directories.add("../../shared")
}
