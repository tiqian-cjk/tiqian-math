package org.tiqian.math.font.opentype

/**
 * Engine tests read the bundled Lete faces as plain fixture files. The engine ships no font and no
 * platform loader; `engine/build.gradle.kts` exposes the JVM platform module's font directory to
 * this test source set only.
 */
internal object LeteFontFixture {
    fun loadRegular(): OpenTypeMathFont = VerifiedOpenTypeMathSnapshotLoader.load(
        fontBytes = read("${LeteSansMathPrebakedData.RegularFileStem}.otf"),
        snapshotBytes = read("${LeteSansMathPrebakedData.RegularFileStem}.tqmath"),
    )

    private fun read(name: String): ByteArray =
        checkNotNull(LeteFontFixture::class.java.getResourceAsStream("/org/tiqian/math/fonts/$name")) {
            "Lete fixture $name is missing from the engine jvmTest resources"
        }.use { it.readBytes() }
}
