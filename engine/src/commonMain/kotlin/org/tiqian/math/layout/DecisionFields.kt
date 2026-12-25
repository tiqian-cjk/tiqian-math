package org.tiqian.math.layout

/** A formula repeats a small set of exact dimensions across noads and measurement passes. */
internal class DecisionNumbers {
    // Use Double for the comparison because JS keeps intermediate Float expressions
    // at double precision. A collision can only evict a value, never round its label.
    private val values = DoubleArray(32)
    private val labels = arrayOfNulls<String>(values.size)

    fun format(value: Float): String {
        val bits = value.toRawBits()
        // Fold the sign and exponent into the low bits: common integral dimensions
        // otherwise all map to slot zero.
        val slot = (bits xor (bits ushr 13) xor (bits ushr 20) xor (bits ushr 27)) and values.lastIndex
        if (values[slot].compareTo(value.toDouble()) == 0) labels[slot]?.let { return it }
        val text = value.toString()
        values[slot] = value.toDouble()
        labels[slot] = text
        return text
    }
}

/** Keep callers independent of string formatting and preserve insertion order. */
internal class DecisionFields(
    private val fields: MutableMap<String, String>,
    private val numbers: DecisionNumbers,
) {
    fun putDetail(name: String, value: Any?) {
        fields[name] = if (value is Float) numbers.format(value) else value.toString()
    }

    fun putDetail(name: String, value: Float) {
        fields[name] = numbers.format(value)
    }
}
