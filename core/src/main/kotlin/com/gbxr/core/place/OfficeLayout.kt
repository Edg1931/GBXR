package com.gbxr.core.place

/** A spot on the tabletop office, in the desk anchor's local meters. +Z faces the wearer. */
data class OfficeSpot(val x: Float, val z: Float)

/** The furniture models in assets/props. */
enum class PropKind(val file: String) {
    WORKSTATION("workstation.glb"),
    FLOOR("floor.glb"),
    BACK_WALL("wall.glb"),
    WATER_COOLER("cooler.glb"),
    COFFEE_STATION("coffee.glb"),
    WHITEBOARD("whiteboard.glb"),
    BULLETIN_BOARD("bulletin.glb"),
    MEETING_TABLE("table.glb"),
    PLANT("plant.glb"),
    CABINET("cabinet.glb"),
}

/**
 * One piece of furniture. [yawDegrees] turns it about Y (0 = its front faces the wearer).
 * [sx]/[sz] stretch it on the floor; only the floor and wall use them.
 */
data class OfficeProp(
    val kind: PropKind,
    val x: Float,
    val z: Float,
    val yawDegrees: Float = 0f,
    val sx: Float = 1f,
    val sz: Float = 1f,
)

/**
 * A miniature office: one workstation per bot in rows, a back wall with a
 * whiteboard and bulletin boards, and side zones for water, coffee and meetings.
 * [water], [coffee] and [meeting] are where a bot stands, next to the furniture.
 * Everything is in "design" meters; the stage shrinks the whole thing by
 * [SCENE_SCALE] so it takes less of the wearer's view. Nothing is outside [bounds].
 */
data class OfficePlan(
    val desks: List<OfficeSpot>,
    val water: OfficeSpot,
    val coffee: OfficeSpot,
    val meeting: OfficeSpot,
    val plants: List<OfficeSpot>,
    val cabinets: List<OfficeSpot>,
    val props: List<OfficeProp>,
    val bounds: DeskBounds,
)

object OfficeLayout {
    /** World size = design size x this, so the office takes about half the view it used to. */
    const val SCENE_SCALE = 0.60f
    /** Top of a seated figure's head, in design meters (the GLB is ~1 m at FIGURE_SCALE 0.2). */
    const val HEAD_TOP = 0.215f

    private const val COLUMN_GAP = 0.20f
    private const val ROW_GAP = 0.24f
    private const val COLUMNS = 6
    private const val SIDE_ZONE = 0.30f
    private const val BACK_ZONE = 0.22f

    fun plan(count: Int): OfficePlan {
        val n = count.coerceAtLeast(1)
        val rows = (n + COLUMNS - 1) / COLUMNS
        val desks = ArrayList<OfficeSpot>(n)
        for (i in 0 until n) {
            val col = i % COLUMNS
            val row = i / COLUMNS
            val colsInRow = minOf(COLUMNS, n - row * COLUMNS)
            val x = (col - (colsInRow - 1) / 2f) * COLUMN_GAP
            val z = ((rows - 1) / 2f - row) * ROW_GAP + 0.04f
            desks += OfficeSpot(x, z)
        }
        val halfW = (desks.maxOf { kotlin.math.abs(it.x) } + 0.08f + SIDE_ZONE).coerceAtLeast(0.55f)
        val frontZ = desks.maxOf { it.z } + 0.12f
        val backZ = desks.minOf { it.z } - BACK_ZONE
        val halfD = maxOf(frontZ, -backZ, 0.45f)
        val wallZ = -halfD + 0.03f
        val boardZ = -halfD + 0.06f
        val sideX = halfW - 0.13f

        val waterProp = OfficeSpot(sideX, -0.16f)
        val coffeeProp = OfficeSpot(-sideX, -0.16f)
        val tableProp = OfficeSpot(sideX, 0.20f)
        val plants = listOf(
            OfficeSpot(-halfW + 0.07f, halfD - 0.07f),
            OfficeSpot(halfW - 0.07f, halfD - 0.07f),
            OfficeSpot(-halfW + 0.07f, -halfD + 0.09f),
        )
        val cabinets = listOf(
            OfficeSpot(halfW - 0.08f, -halfD + 0.08f),
            OfficeSpot(-sideX, 0.18f),
        )
        val props = buildList {
            add(OfficeProp(PropKind.FLOOR, 0f, 0f, sx = halfW * 2f, sz = halfD * 2f))
            add(OfficeProp(PropKind.BACK_WALL, 0f, wallZ, sx = halfW * 2f - 0.02f))
            desks.forEach { add(OfficeProp(PropKind.WORKSTATION, it.x, it.z)) }
            add(OfficeProp(PropKind.WHITEBOARD, 0f, boardZ))
            add(OfficeProp(PropKind.BULLETIN_BOARD, -0.36f, boardZ))
            add(OfficeProp(PropKind.BULLETIN_BOARD, 0.36f, boardZ))
            add(OfficeProp(PropKind.WATER_COOLER, waterProp.x, waterProp.z, yawDegrees = -90f))
            add(OfficeProp(PropKind.COFFEE_STATION, coffeeProp.x, coffeeProp.z, yawDegrees = 90f))
            add(OfficeProp(PropKind.MEETING_TABLE, tableProp.x, tableProp.z, yawDegrees = 90f))
            plants.forEach { add(OfficeProp(PropKind.PLANT, it.x, it.z)) }
            cabinets.forEach { add(OfficeProp(PropKind.CABINET, it.x, it.z, yawDegrees = if (it.x > 0) -90f else 90f)) }
        }
        return OfficePlan(
            desks = desks,
            water = OfficeSpot(waterProp.x - 0.08f, waterProp.z),
            coffee = OfficeSpot(coffeeProp.x + 0.09f, coffeeProp.z),
            meeting = OfficeSpot(tableProp.x - 0.10f, tableProp.z),
            plants = plants,
            cabinets = cabinets,
            props = props,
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
