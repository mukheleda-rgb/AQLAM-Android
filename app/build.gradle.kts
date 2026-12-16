plugins {
 id("com.android.application")
 id("org.jetbrains.kotlin.android")
 id("org.jetbrains.kotlin.plugin.compose")
 id("org.jetbrains.kotlin.kapt")
}
android {
 namespace = "com.aqlam.reader"
 compileSdk = 35
 defaultConfig {
  applicationId = "com.aqlam.reader"
  minSdk = 26
  targetSdk = 35
  versionCode = 38
  versionName = "1.0.0-rc4"
 }
 buildFeatures { compose = true }
 packaging { resources { excludes += setOf("META-INF/DEPENDENCIES","META-INF/LICENSE","META-INF/LICENSE.txt","META-INF/NOTICE","META-INF/NOTICE.txt","META-INF/INDEX.LIST","META-INF/versions/9/module-info.class") } }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget = "17" }
}
dependencies {
 implementation("org.apache.poi:poi-scratchpad:5.4.1")
 implementation("com.github.junrar:junrar:8.1.2")
 implementation("androidx.work:work-runtime-ktx:2.10.0")
 implementation("androidx.room:room-runtime:2.6.1")
 implementation("androidx.room:room-ktx:2.6.1")
 kapt("androidx.room:room-compiler:2.6.1")
 implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.json:json:20240303")
 implementation("com.google.mlkit:text-recognition:16.0.1")
 implementation(platform("androidx.compose:compose-bom:2024.12.01"))
 implementation("androidx.activity:activity-compose:1.9.3")
 implementation("androidx.compose.material3:material3")
 implementation("androidx.compose.foundation:foundation")
}

