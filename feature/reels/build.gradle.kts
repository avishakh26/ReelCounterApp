plugins {
    alias(libs.plugins.reelcounter.android.feature)
}

android {
    namespace = "com.reelcounter.feature.reels"
}

dependencies {
    implementation(libs.coil.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
}
