package org.tiqian.math.font.opentype

/**
 * Lowercase hex SHA-256 used to verify font identity before a MATH snapshot is attached. JVM and
 * Android use `java.security.MessageDigest`, which is 6–8x faster on font-sized inputs; other targets
 * use [Sha256]. Both must produce identical digests.
 */
internal expect fun sha256Hex(input: ByteArray): String

internal fun ByteArray.toLowerHex(): String = joinToString("") { byte ->
    (byte.toInt() and 0xff).toString(16).padStart(2, '0')
}

/** FIPS 180-4 SHA-256 for targets without a platform digest. */
internal object Sha256 {
    fun hex(input: ByteArray): String = digest(input).toLowerHex()

    fun digest(input: ByteArray): ByteArray {
        val h = InitialHash.copyOf()
        val w = IntArray(64)
        val fullBlocksEnd = input.size - input.size % 64
        for (offset in 0 until fullBlocksEnd step 64) compress(input, offset, h, w)

        // Only the trailing partial block and the length field need a padded copy.
        val remaining = input.size - fullBlocksEnd
        val tail = ByteArray(if (remaining < 56) 64 else 128)
        input.copyInto(tail, startIndex = fullBlocksEnd)
        tail[remaining] = 0x80.toByte()
        val bitLength = input.size.toLong() * 8
        for (i in 0 until 8) {
            tail[tail.size - 1 - i] = (bitLength ushr (8 * i)).toByte()
        }
        for (offset in tail.indices step 64) compress(tail, offset, h, w)
        return ByteArray(32) { i -> (h[i / 4] ushr (24 - 8 * (i % 4))).toByte() }
    }

    private fun compress(message: ByteArray, block: Int, h: IntArray, w: IntArray) {
        for (t in 0 until 16) {
            val o = block + t * 4
            w[t] = (message[o].toInt() and 0xff shl 24) or
                (message[o + 1].toInt() and 0xff shl 16) or
                (message[o + 2].toInt() and 0xff shl 8) or
                (message[o + 3].toInt() and 0xff)
        }
        for (t in 16 until 64) {
            val s0 = w[t - 15].rotateRight(7) xor w[t - 15].rotateRight(18) xor (w[t - 15] ushr 3)
            val s1 = w[t - 2].rotateRight(17) xor w[t - 2].rotateRight(19) xor (w[t - 2] ushr 10)
            w[t] = w[t - 16] + s0 + w[t - 7] + s1
        }
        var a = h[0]
        var b = h[1]
        var c = h[2]
        var d = h[3]
        var e = h[4]
        var f = h[5]
        var g = h[6]
        var hh = h[7]
        for (t in 0 until 64) {
            val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
            val ch = (e and f) xor (e.inv() and g)
            val temp1 = hh + s1 + ch + RoundConstants[t] + w[t]
            val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val temp2 = s0 + maj
            hh = g
            g = f
            f = e
            e = d + temp1
            d = c
            c = b
            b = a
            a = temp1 + temp2
        }
        h[0] += a
        h[1] += b
        h[2] += c
        h[3] += d
        h[4] += e
        h[5] += f
        h[6] += g
        h[7] += hh
    }

    private val InitialHash = intArrayOf(
        0x6a09e667, -0x4498517b, 0x3c6ef372, -0x5ab00ac6,
        0x510e527f, -0x64fa9774, 0x1f83d9ab, 0x5be0cd19,
    )

    private val RoundConstants = longArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
    ).let { constants -> IntArray(constants.size) { constants[it].toInt() } }
}
