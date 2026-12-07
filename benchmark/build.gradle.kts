plugins {
    id("com.android.test")
    id("androidx.baselineprofile")
}

android {
    namespace = "com.ziyaulhuk.alexa.benchmark"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk {
            version = release(26)
        }
        targetSdk {
            version = release(37)
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The module the baseline profile is generated for.
        targetProjectPath = ":app"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// The baselineprofile plugin creates the benchmark*/nonMinified* build types
// during evaluation. The tested app is minified, which trips AGP's
// checkTestedAppObfuscation safety heuristic on the benchmark (measurement)
// variant. That heuristic only matters for remapping stack traces in
// obfuscated-app benchmarks; baseline-profile generation runs on the
// nonMinified variant, so the check is disabled here.
tasks.matching { it.name.startsWith("checkTestedAppObfuscation") }.configureEach {
    enabled = false
}

dependencies {
    implementation(project(":app"))
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test:runner:1.7.0")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.5.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.0")
}
