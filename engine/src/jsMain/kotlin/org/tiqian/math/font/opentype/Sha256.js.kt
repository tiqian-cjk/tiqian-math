package org.tiqian.math.font.opentype

internal actual fun sha256Hex(input: ByteArray): String = Sha256.hex(input)
