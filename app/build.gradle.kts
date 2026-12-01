plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.aptech.kinoremo"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.aptech.kinoremo"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            // Signed with debug key so release APK installs immediately
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    // Firebase will be added in next step for presence + commands
}
