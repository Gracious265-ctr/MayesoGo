# app/build.gradle.kts (dependencies)
```kotlin
val room = "2.6.1"
implementation("androidx.room:room-runtime:$room")
implementation("androidx.room:room-ktx:$room")
ksp("androidx.room:room-compiler:$room")
implementation("androidx.work:work-runtime-ktx:2.9.1")
implementation("com.google.android.gms:play-services-location:21.3.0")
implementation("com.google.mlkit:barcode-scanning:17.3.0")
implementation("androidx.camera:camera-camera2:1.3.4")
implementation("androidx.camera:camera-lifecycle:1.3.4")
implementation("androidx.camera:camera-view:1.3.4")
implementation("com.squareup.retrofit2:retrofit:2.11.0")
implementation("com.squareup.retrofit2:converter-gson:2.11.0")
implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
implementation("androidx.navigation:navigation-compose:2.8.0")
implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
```
Package name: `com.mayesogo.app`  |  minSdk 26  |  Plugins: com.android.application, kotlin-android, ksp, compose
Permissions: INTERNET, ACCESS_FINE_LOCATION, CAMERA. Use `window.setFlags(FLAG_SECURE)` on the exam screen.
