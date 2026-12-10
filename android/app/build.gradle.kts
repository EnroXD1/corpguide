plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}

android {
    namespace = "ru.tulsu.corpguide"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.tulsu.corpguide"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "ru.tulsu.corpguide.acceptance.DirectoryAcceptance"
    }

    providers.environmentVariable("CORPGUIDE_KEYSTORE").orNull?.let { path ->
        signingConfigs.getByName("debug") { storeFile = file(path) }
    }
    providers.gradleProperty("corpGuideDebugCertRes").orNull?.let { path ->
        sourceSets["debug"].res.srcDir(path)
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }
kapt { arguments { arg("room.schemaLocation", "$projectDir/schemas") } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    kapt("androidx.room:room-compiler:2.7.2")
    implementation("androidx.work:work-runtime-ktx:2.10.2")
    androidTestImplementation("androidx.core:core-ktx:1.13.1")
}
