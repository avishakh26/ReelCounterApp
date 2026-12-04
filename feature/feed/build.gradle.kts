plugins {
    alias(libs.plugins.reelcounter.android.feature)
}

android {
    namespace = "com.reelcounter.feature.feed"
}

dependencies {
    // Post photos.
    implementation(libs.coil.compose)
}
