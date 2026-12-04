plugins {
    alias(libs.plugins.reelcounter.android.feature)
}

android {
    namespace = "com.reelcounter.feature.create"
}

dependencies {
    // Previews of the picked photos.
    implementation(libs.coil.compose)
}
