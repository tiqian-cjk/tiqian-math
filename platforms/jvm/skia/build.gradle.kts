import org.gradle.api.tasks.testing.Test

plugins {
    kotlin("multiplatform")
}

kotlin {
    jvm()

    sourceSets {
        jvmMain.dependencies {
            api(project(":engine"))
            api(rootProject.extra["skikoAwt"] as String)
        }
        // The bundled Lete faces; the root build decides between source and compiled runtime faces.
        getByName("jvmMain").resources.setSrcDirs(listOf(rootProject.extra["leteJvmResources"]))
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(project(":font:stix"))
            runtimeOnly(rootProject.extra["skikoAwtRuntime"] as String)
        }
        // Test fixtures shared with :conformance, which compiles the same directory.
        jvmTest.get().kotlin.srcDir("src/sharedTest/kotlin")
    }
}

tasks.named<Test>("jvmTest") {
    systemProperty(
        "tiqianLeteSourceRegularFont",
        rootProject.extra["leteSourceRegularFont"] as String,
    )
}
