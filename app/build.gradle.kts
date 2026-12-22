plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val phoneSplits = providers.gradleProperty("phoneSplits").map(String::toBoolean).orElse(false)
val releaseStore = providers.environmentVariable("KEYSTORE_PATH").orNull?.takeIf(String::isNotBlank)
val storePasswordValue = providers.environmentVariable("KEYSTORE_PASSWORD").orNull?.takeIf(String::isNotBlank)
val releaseAlias = providers.environmentVariable("KEY_ALIAS").orNull?.takeIf(String::isNotBlank)
val keyPasswordValue = providers.environmentVariable("KEY_PASSWORD").orNull?.takeIf(String::isNotBlank)
val releaseInputs = listOf(releaseStore, storePasswordValue, releaseAlias, keyPasswordValue)
val canSignRelease = releaseInputs.all { it != null }
require(canSignRelease || releaseInputs.all { it == null }) {
    "Supply all four existing signing environment variables, or omit all of them for QA."
}

android {
    namespace = "com.aqlam.reader"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "com.aqlam.reader"
        minSdk = 26
        targetSdk = 35
        versionCode = 56
        versionName = "1.0.0-rc22"
    }
    buildFeatures { compose = true }
    packaging {
        resources.excludes += setOf(
            "META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/NOTICE",
            "META-INF/NOTICE.txt", "META-INF/INDEX.LIST", "META-INF/versions/9/module-info.class",
        )
    }
    splits {
        abi {
            isEnable = phoneSplits.get()
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }
    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = file(requireNotNull(releaseStore)).also {
                    require(it.isFile) { "Configured release keystore was not found." }
                }
                storePassword = requireNotNull(storePasswordValue)
                keyAlias = requireNotNull(releaseAlias)
                keyPassword = requireNotNull(keyPasswordValue)
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (canSignRelease) signingConfig = signingConfigs.getByName("release")
        }
        create("qa") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    // A debug key may sign QA only. Do not register an unsigned Release packaging task.
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.enable = canSignRelease
    }
}

dependencies {
    implementation("org.apache.poi:poi-scratchpad:6.0.1")
    implementation("com.github.junrar:junrar:8.1.2")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
}
