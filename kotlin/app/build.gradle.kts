plugins { id("com.android.application") }

dependencies {
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18")
}

android {
    namespace = "com.widgets.gallery"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.widgets.gallery"
        minSdk = 28
        targetSdk = 36
        versionCode = 13
        versionName = "0.4.0"
    }
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        }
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
