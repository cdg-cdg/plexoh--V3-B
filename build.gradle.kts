import com.github.benmanes.gradle.versions.updates.DependencyUpdatesTask

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.hilt.android) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.kover) apply false
    alias(libs.plugins.dependency.analysis)
    alias(libs.plugins.ben.manes.versions)
    id("com.google.gms.google-services") version "4.4.2" apply false
}

tasks.withType<DependencyUpdatesTask>().configureEach {
    rejectVersionIf {
        val nonStable = listOf("alpha", "beta", "rc", "cr", "m", "preview", "dev", "snapshot")
            .any { qualifier ->
                candidate.version.contains(qualifier, ignoreCase = true)
            }
        nonStable
    }
}
