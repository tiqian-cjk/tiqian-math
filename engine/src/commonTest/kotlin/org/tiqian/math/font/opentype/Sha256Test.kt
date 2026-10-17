package org.tiqian.math.font.opentype

import kotlin.test.Test
import kotlin.test.assertEquals

class Sha256Test {
    @Test
    fun matchesFips180ExampleVectors() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Sha256.hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.hex("abc".encodeToByteArray()),
        )
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
    }

    @Test
    fun platformDigestAgreesWithCommonImplementation() {
        var seed = 0x2545F491
        val inputs = listOf(0, 1, 55, 56, 63, 64, 65, 1000, 70_001).map { size ->
            ByteArray(size) {
                seed = seed * 1_103_515_245 + 12_345
                (seed ushr 16).toByte()
            }
        }
        inputs.forEach { input -> assertEquals(Sha256.hex(input), sha256Hex(input), "size ${input.size}") }
    }

    @Test
    fun handlesPaddingThatSpillsIntoASecondBlock() {
        // 56..63 bytes leave no room for the 64-bit length in the first block.
        assertEquals(
            "b35439a4ac6f0948b6d6f9e3c6af0f5f590ce20f1bde7090ef7970686ec6738a",
            Sha256.hex(ByteArray(56) { 'a'.code.toByte() }),
        )
        assertEquals(
            "ffe054fe7ae0cb6dc65c3af9b61d5209f439851db43d0ba5997337df154668eb",
            Sha256.hex(ByteArray(64) { 'a'.code.toByte() }),
        )
    }
}
