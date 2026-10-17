package org.tiqian.math.font.opentype

import java.security.MessageDigest

internal actual fun sha256Hex(input: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(input).toLowerHex()
