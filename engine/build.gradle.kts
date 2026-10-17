plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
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
        // Font fixtures only: the bundled faces belong to the JVM platform module.
        jvmTest.get().resources.srcDir(
            rootProject.layout.projectDirectory.dir("platforms/jvm/skia/src/jvmMain/resources"),
        )
    }
}
