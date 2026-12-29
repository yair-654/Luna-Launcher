plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

android {
    namespace = "io.github.yair654.launcher"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.yair654.launcher"
        minSdk = 28
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // The release key is never in the repository. Without it a release build comes out unsigned.
    val key = System.getenv("KEYSTORE_FILE")
    if (!key.isNullOrEmpty()) signingConfigs.create("release") {
        storeFile = file(key)
        storePassword = System.getenv("KEYSTORE_PASSWORD")
        keyAlias = "luna"
        keyPassword = System.getenv("KEYSTORE_PASSWORD")
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Android's own scrolling list, and the arithmetic of the sums in the search.
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("com.ezylang:EvalEx:3.8.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
