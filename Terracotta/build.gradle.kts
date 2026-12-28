plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "net.burningtnt.terracotta"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 26
        // proguard-rules.pro below keeps the names libterracotta.so looks up (native methods,
        // onVpnServiceStateChanged, and the callback/request interfaces). A library module's
        // proguardFiles are only applied when the library itself is optimised, so without this
        // line those rules never reach the app's release R8 run and the names get renamed.
        consumerProguardFiles("proguard-rules.pro")
    }

    lint {
        targetSdk = 34
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
}