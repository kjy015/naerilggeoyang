import java.util.Properties

val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.alarm.naerilggeoyang"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.alarm.naerilggeoyang"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val searchClientId = localProperties.getProperty("NAVER_SEARCH_CLIENT_ID") ?: ""
        val searchClientSecret = localProperties.getProperty("NAVER_SEARCH_CLIENT_SECRET") ?: ""

        buildConfigField("String", "NAVER_SEARCH_CLIENT_ID", "\"$searchClientId\"")
        buildConfigField("String", "NAVER_SEARCH_CLIENT_SECRET", "\"$searchClientSecret\"")
    }

    buildFeatures {
        buildConfig = true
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
    kotlinOptions {
        jvmTarget = "11"
    }
}

dependencies {
    implementation("com.google.android.gms:play-services-location:21.2.0")
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    // 네이버 지도 SDK
    implementation("com.naver.maps:map-sdk:3.21.0")
}