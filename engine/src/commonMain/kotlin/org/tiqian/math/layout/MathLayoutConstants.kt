package org.tiqian.math.layout

import org.tiqian.math.core.MathAtomClass

/*
 * TeX, LaTeX and amsmath policy constants shared by the layout files. They used to live on
 * MathLayoutPass's companion object; they carry no per-pass state.
 */

internal const val GEOMETRY_EPSILON_PX = 0.02f
internal const val TEX_MU_PER_EM = 18f
internal const val LATEX_XETEX_GENFRAC_DISPLAY_DELIMITER_EM = 2.39f
internal const val LATEX_XETEX_GENFRAC_TEXT_DELIMITER_EM = 1f
internal const val LATEX_XETEX_GENFRAC_SCRIPT_DELIMITER_EM = 1.45f
internal const val LATEX_XETEX_GENFRAC_SCRIPT_SCRIPT_DELIMITER_EM = 1.35f
// Reviewed amsmath/XeTeX showbox policy: matrix/aligned rows use a 0.7em/0.3em strut,
// cases applies arraystretch=1.2, and aligned inserts its named inter-row separation.
internal const val TEX_ARRAY_STRUT_ASCENT_EM = 0.7f
internal const val TEX_ARRAY_STRUT_DESCENT_EM = 0.3f
internal const val TEX_CASES_STRUT_ASCENT_EM = 0.84f
internal const val TEX_CASES_STRUT_DESCENT_EM = 0.36f
internal const val TEX_ALIGNED_ROW_GAP_EM = 1f / 6f
internal const val TEX_SMALL_MATRIX_LINE_SKIP_EM = 3f / 32f
internal const val TEX_ALIGNED_PAIR_GAP_EM = 2f
internal const val TEX_ARRAY_INTERCOLUMN_EM = 1f
internal const val TEX_ARRAY_COLUMN_SEPARATION_EM = 0.5f
internal const val CSS_PIXELS_PER_INCH = 96f
internal const val TEX_POINTS_PER_INCH = 72.27f
internal const val BIG_POINTS_PER_INCH = 72f
internal const val CENTIMETERS_PER_INCH = 2.54f
internal const val MILLIMETERS_PER_INCH = 25.4f
internal const val TEX_POINT_TO_PX = CSS_PIXELS_PER_INCH / TEX_POINTS_PER_INCH
internal const val AMSMATH_BIG_SIZE_SCALE = 1.2f
internal const val DEFAULT_SCRIPT_SPACE_PT = 0.5f
internal const val DEFAULT_FBOX_SEPARATION_PT = 3f
internal const val DEFAULT_FBOX_RULE_THICKNESS_PT = 0.4f
internal const val DEFAULT_ARRAY_RULE_THICKNESS_PT = 0.4f
internal const val DEFAULT_CANCEL_LINE_THICKNESS_PT = 0.4f
internal const val DEFAULT_CANCEL_MINIMUM_WIDTH_PT = 2f
internal const val DEFAULT_CANCEL_MINIMUM_TOTAL_HEIGHT_PT = 6f
internal const val DEFAULT_CANCEL_WIDE_MINIMUM_WIDTH_PT = 8f
internal const val DEFAULT_CANCEL_TALL_MINIMUM_HEIGHT_PT = 8f
internal const val DEFAULT_CANCEL_LINE_EXTENSION_PT = 2f
internal const val DEFAULT_CANCEL_MAXIMUM_DERIVED_POINT_FACTOR = 8f
internal const val BIG_POINT_TO_PX = CSS_PIXELS_PER_INCH / BIG_POINTS_PER_INCH

internal val CANCEL_WIDE_SLOPES = listOf(6 to 1, 4 to 1, 2 to 1, 4 to 3, 1 to 1)
internal val CANCEL_TALL_SLOPES = listOf(1 to 6, 1 to 4, 1 to 2, 3 to 4, 1 to 1)
internal val CANCEL_TALL_WIDTH_FACTORS = listOf(0.16f, 0.25f, 0.5f, 0.75f, 1f)

internal val NEGATED_RELATION_SCALARS = mapOf(
    0x003D to 0x2260,
    0x003C to 0x226E,
    0x003E to 0x226F,
    0x2190 to 0x219A,
    0x2192 to 0x219B,
    0x2194 to 0x21AE,
    0x21D0 to 0x21CD,
    0x21D2 to 0x21CF,
    0x21D4 to 0x21CE,
    0x2208 to 0x2209,
    0x220B to 0x220C,
    0x2223 to 0x2224,
    0x2225 to 0x2226,
    0x223C to 0x2241,
    0x2243 to 0x2244,
    0x2245 to 0x2247,
    0x2248 to 0x2249,
    0x2261 to 0x2262,
    0x2264 to 0x2270,
    0x2265 to 0x2271,
    0x2282 to 0x2284,
    0x2283 to 0x2285,
    0x2286 to 0x2288,
    0x2287 to 0x2289,
)

internal val binaryLeftCanceller = setOf(
    MathAtomClass.Binary,
    MathAtomClass.Opening,
    MathAtomClass.Relation,
    MathAtomClass.Operator,
    MathAtomClass.Punctuation,
)
internal val binaryRightCanceller = setOf(
    MathAtomClass.Relation,
    MathAtomClass.Closing,
    MathAtomClass.Punctuation,
)
