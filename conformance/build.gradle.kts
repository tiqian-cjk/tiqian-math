plugins {
    kotlin("jvm")
}

// Kernel conformance suite: engine behavior (TeX oracles, structural goldens, corpus sweeps)
// checked through a reference backend. It is not published. The JVM Skia backend is the current
// reference; adapter-specific tests stay in their platform module.
// Skia test fixtures are compiled into both this suite and jvm-skia's own jvmTest.
sourceSets.test {
    kotlin.srcDir(rootProject.file("platforms/jvm/skia/src/sharedTest/kotlin"))
}

dependencies {
    testImplementation(project(":platforms:jvm:skia"))
    testImplementation(project(":font:stix"))
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly(rootProject.extra["skikoAwtRuntime"] as String)
}

tasks.test {
    useJUnitPlatform()
}
