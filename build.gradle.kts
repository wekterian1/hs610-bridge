plugins {
    // AGP 8.7.x requires Gradle >= 8.9; we stay on 8.5.2 so the already
    // downloaded Gradle 8.7 works (slow PRoot network, 130 MB per download).
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}
