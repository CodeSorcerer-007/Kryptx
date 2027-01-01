// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.compose.compiler) apply false
  alias(libs.plugins.kotlin.serialization) apply false
  alias(libs.plugins.roborazzi) apply false
}

// The aggregate report needs execution data from the library tests as well as the app.
subprojects {
    pluginManager.withPlugin("com.android.library") {
        pluginManager.apply("jacoco")
        val version = rootProject.libs.versions.jacoco.get()
        extensions.configure<org.gradle.testing.jacoco.plugins.JacocoPluginExtension> {
            toolVersion = version
        }
        extensions.configure<com.android.build.api.dsl.LibraryExtension> {
            testCoverage.jacocoVersion = version
            buildTypes.named("debug") { enableUnitTestCoverage = true }
        }
    }
}
