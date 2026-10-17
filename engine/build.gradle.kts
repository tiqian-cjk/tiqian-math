import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    // jvmAndAndroidMain holds actuals that both JVM-based targets get from java.* (SHA-256 today).
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndAndroid") {
                withJvm()
                withCompilations { it.target.platformType == KotlinPlatformType.androidJvm }
            }
        }
    }
    jvm()
    android {
        namespace = "org.tiqian.math.engine"
        compileSdk = 37
        minSdk = 23
        withHostTest {}
    }
    js(IR) {
        nodejs()
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
        // Font fixtures only: the same Lete faces jvm-skia ships, compiled ones in release builds.
        jvmTest.get().resources.srcDir(rootProject.extra["leteJvmResources"]!!)
    }
}
