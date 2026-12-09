package com.gbxr.core.place

/** A spot on the tabletop office, in the desk anchor's local meters. +Z faces the wearer. */
data class OfficeSpot(val x: Float, val z: Float)

/**
 * A miniature office: one desk per bot, in rows, plus the places they walk to on purpose.
 * Nothing is placed outside [bounds].
 */
data class OfficePlan(
    val desks: List<OfficeSpot>,
    val water: OfficeSpot,
    val coffee: OfficeSpot,
    val meeting: OfficeSpot,
    val plants: List<OfficeSpot>,
    val cabinets: List<OfficeSpot>,
    val bounds: DeskBounds,
)

object OfficeLayout {
    private const val COLUMN_GAP = 0.20f
    private const val ROW_GAP = 0.24f
    private const val COLUMNS = 6

    fun plan(count: Int): OfficePlan {
        val n = count.coerceAtLeast(1)
        val rows = (n + COLUMNS - 1) / COLUMNS
        val desks = ArrayList<OfficeSpot>(n)
        for (i in 0 until n) {
            val col = i % COLUMNS
            val row = i / COLUMNS
            val colsInRow = minOf(COLUMNS, n - row * COLUMNS)
            val x = (col - (colsInRow - 1) / 2f) * COLUMN_GAP
            val z = ((rows - 1) / 2f - row) * ROW_GAP
            desks += OfficeSpot(x, z)
        }
        val halfW = (desks.maxOf { kotlin.math.abs(it.x) } + 0.28f).coerceAtLeast(0.55f)
        val halfD = (desks.maxOf { kotlin.math.abs(it.z) } + 0.26f).coerceAtLeast(0.45f)
        return OfficePlan(
            desks = desks,
            water = OfficeSpot(halfW - 0.16f, 0f),
            coffee = OfficeSpot(-halfW + 0.16f, 0f),
            meeting = OfficeSpot(0f, halfD - 0.18f),
            plants = listOf(
                OfficeSpot(-halfW + 0.12f, halfD - 0.12f),
                OfficeSpot(halfW - 0.12f, -halfD + 0.12f),
            ),
            cabinets = listOf(
                OfficeSpot(-0.28f, -halfD + 0.12f),
                OfficeSpot(0.28f, -halfD + 0.12f),
            ),
            bounds = DeskBounds(halfW, halfD),
        )
    }
}

/** Who walks to whose desk when the work actually changes hands. */
fun deskPartner(id: String): String? = when (id) {
    "lisa" -> "clair" // listing launch hands the file to the closer
    "clair" -> "addie" // the closer hands paperwork to admin
    "mark" -> "maggie" // campaigns go to Golden Group marketing
    "bobby" -> "wes" // a tour question goes to the web person
    "penny" -> "reggie" // numbers go to the records bot
    "coder" -> "invention"
    "joe3d" -> "giftgiver"
    "caller" -> "personal"
    "chief" -> "addie"
    else -> null
}
