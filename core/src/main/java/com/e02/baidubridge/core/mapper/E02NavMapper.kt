package com.e02.baidubridge.core.mapper

import com.e02.baidubridge.core.protocol.LaneItem

/**
 * Pure JVM mapper converting Baidu Map Auto 22.2.1 enums/structs to ECARX E02 target IDs.
 * Target IDs match ecarx.naviservice.map.baidu.b (f4642a / d) verified from E02 ROM.
 *
 * NOTE: Baidu 22.2.1 TurnInfo.turnKind ints and LaneItem directionList are NOT identical to legacy
 * hudsdk strings; these mappings cover standard Baidu Auto SDK enum values and should be fine-tuned
 * against live vehicle logs in M2.
 */
object E02NavMapper {

    // E02 TurnId target values (from ecarx.naviservice.map.baidu.b.f4642a)
    const val E02_TURN_START = 101
    const val E02_TURN_LEFT = 102
    const val E02_TURN_RIGHT = 103
    const val E02_TURN_LEFT_FRONT = 104
    const val E02_TURN_RIGHT_FRONT = 105
    const val E02_TURN_LEFT_BACK = 106
    const val E02_TURN_RIGHT_BACK = 107
    const val E02_TURN_BACK = 108
    const val E02_TURN_FRONT = 109
    const val E02_TURN_VIA = 110
    const val E02_TURN_RING = 111
    const val E02_TURN_RING_OUT = 112
    const val E02_TURN_TOLLGATE = 114
    const val E02_TURN_DEST = 115
    const val E02_TURN_ALONG_STRAIGHT = 120
    const val E02_TURN_RING_LEFT = 141
    const val E02_TURN_RING_RIGHT = 142
    const val E02_TURN_RING_BACK = 143
    const val E02_TURN_LEFT_SIDE = 147
    const val E02_TURN_RIGHT_SIDE = 148
    const val E02_TURN_LEFT_SIDE_MAIN = 149
    const val E02_TURN_RIGHT_SIDE_MAIN = 150
    const val E02_TURN_LEFT_SIDE_IC = 155
    const val E02_TURN_RIGHT_SIDE_IC = 156
    const val E02_TURN_BRANCH_LEFT = 157
    const val E02_TURN_BRANCH_CENTER = 158
    const val E02_TURN_BRANCH_RIGHT = 159
    const val E02_TURN_BRANCH_LEFT_STRAIGHT = 160
    const val E02_TURN_BRANCH_RIGHT_STRAIGHT = 161
    const val E02_TURN_LF_2BRANCH_LEFT = 171
    const val E02_TURN_LF_2BRANCH_RIGHT = 172
    const val E02_TURN_RF_2BRANCH_LEFT = 176
    const val E02_TURN_RF_2BRANCH_RIGHT = 177
    const val E02_TURN_FERRY = 184
    const val E02_TURN_RING_LEFT_BACK = 185
    const val E02_TURN_RING_LEFT_FRONT = 186
    const val E02_TURN_RING_RIGHT_BACK = 187
    const val E02_TURN_RING_RIGHT_FRONT = 188

    // Bit flags for combining Baidu LaneDirection values into E02 lane icon IDs
    private const val DIR_STRAIGHT = 1
    private const val DIR_LEFT = 2
    private const val DIR_RIGHT = 4
    private const val DIR_UTURN = 8

    /**
     * Maps Baidu 22.2.1 Constants.TurnKind (1..82) strictly to E02 TurnId (b.f4642a).
     */
    fun mapTurnKindToE02TurnId(turnKind: Int, isStraight: Boolean = false): Int {
        if (isStraight) return E02_TURN_ALONG_STRAIGHT
        return when (turnKind) {
            1 -> E02_TURN_FRONT
            2 -> E02_TURN_RIGHT_FRONT
            3 -> E02_TURN_RIGHT
            4 -> E02_TURN_RIGHT_BACK
            5 -> E02_TURN_BACK
            6 -> E02_TURN_LEFT_BACK
            7 -> E02_TURN_LEFT
            8 -> E02_TURN_LEFT_FRONT
            9 -> E02_TURN_RING
            10 -> E02_TURN_RING_OUT
            11 -> E02_TURN_LEFT_SIDE
            12 -> E02_TURN_RIGHT_SIDE
            13 -> E02_TURN_LEFT_SIDE_MAIN
            14 -> E02_TURN_BRANCH_LEFT
            15 -> E02_TURN_RIGHT_SIDE_MAIN
            16 -> E02_TURN_BRANCH_RIGHT
            17 -> E02_TURN_BRANCH_CENTER
            18 -> E02_TURN_LEFT_SIDE_IC
            19 -> E02_TURN_RIGHT_SIDE_IC
            20, 39 -> E02_TURN_BRANCH_LEFT
            21, 41 -> E02_TURN_BRANCH_RIGHT
            22, 40 -> E02_TURN_BRANCH_CENTER
            23 -> E02_TURN_START
            24 -> E02_TURN_DEST
            25, 26, 27, 28 -> E02_TURN_VIA
            29, 30 -> E02_TURN_FERRY
            31 -> E02_TURN_TOLLGATE
            32, 34, 36, 42 -> E02_TURN_BRANCH_LEFT_STRAIGHT
            33, 35, 38, 44 -> E02_TURN_BRANCH_RIGHT_STRAIGHT
            37, 43 -> E02_TURN_BRANCH_CENTER
            45, 47, 78, 80 -> E02_TURN_BRANCH_LEFT_STRAIGHT
            46, 49, 79, 81 -> E02_TURN_BRANCH_RIGHT_STRAIGHT
            48, 82 -> E02_TURN_BRANCH_CENTER
            50, 51, 52, 53, 54 -> E02_TURN_LEFT
            55, 56, 57, 58, 59 -> E02_TURN_RIGHT
            60 -> E02_TURN_LF_2BRANCH_LEFT
            61 -> E02_TURN_LF_2BRANCH_RIGHT
            62 -> E02_TURN_RF_2BRANCH_LEFT
            63 -> E02_TURN_RF_2BRANCH_RIGHT
            64, 65, 66, 67, 68 -> E02_TURN_BACK
            69 -> E02_TURN_RING_OUT
            70 -> E02_TURN_RING_RIGHT_FRONT
            71 -> E02_TURN_RING_RIGHT
            72 -> E02_TURN_RING_RIGHT_BACK
            73 -> E02_TURN_RING_BACK
            74 -> E02_TURN_RING_LEFT_BACK
            75 -> E02_TURN_RING_LEFT
            76 -> E02_TURN_RING_LEFT_FRONT
            77 -> E02_TURN_ALONG_STRAIGHT
            else -> E02_TURN_FRONT
        }
    }

    /**
     * Maps Baidu 22.2.1 structured LaneItem (directionList + laneTypeInfo) to E02 MapLanesInfo icon ID.
     * Verified against Baidu Constants.java:
     * - LaneDirectionType: 0=NONE, 1=FRONT, 2=LEFT, 3=RIGHT, 4=BACK(u-turn), 5=LEFT_SLOPING,
     *   6=RIGHT_SLOPING, 7=RIGHT_BACK
     * - LaneValidType: 0=NORMAL(dark), 1=POSSIBLE(bright), 2=IMPOSSIBLE(dark)
     * - LaneType: 2/3=BUS, 4=AVAILABLE(variable), 5=HOV, 6=TIDAL_TEXT, 7=TIDAL_FRONT, 8=TIDAL_AVAILABLE
     */
    fun mapLaneItemToE02LaneIcon(item: LaneItem): Int {
        val anyBright = item.directionList.any { it.validType == 1 }
        when (item.laneTypeInfo?.laneType) {
            2, 3 -> return if (anyBright) 61 else 54
            4 -> return 62
            5 -> return if (anyBright) 101 else 102
            6 -> return if (anyBright) 95 else 96
            7 -> return if (anyBright) 97 else 98
            8 -> return if (anyBright) 100 else 99
        }
        if (item.directionList.isEmpty()) return 0
        var presentMask = 0
        var brightMask = 0
        for (dir in item.directionList) {
            val bit = when (dir.direction) {
                1 -> DIR_STRAIGHT
                2, 5 -> DIR_LEFT
                3, 6 -> DIR_RIGHT
                4, 7 -> DIR_UTURN
                else -> 0
            }
            if (bit != 0) {
                presentMask = presentMask or bit
                if (dir.validType == 1) {
                    brightMask = brightMask or bit
                }
            }
        }
        val maskAnyBright = brightMask != 0
        return when (presentMask) {
            DIR_STRAIGHT -> if (maskAnyBright) 15 else 0
            DIR_LEFT -> if (maskAnyBright) 16 else 1
            DIR_RIGHT -> if (maskAnyBright) 18 else 3
            DIR_UTURN -> if (maskAnyBright) 20 else 5
            DIR_STRAIGHT or DIR_LEFT -> when {
                brightMask == (DIR_STRAIGHT or DIR_LEFT) -> 17
                brightMask == DIR_LEFT -> 31
                brightMask == DIR_STRAIGHT -> 30
                else -> 2
            }
            DIR_STRAIGHT or DIR_RIGHT -> when {
                brightMask == (DIR_STRAIGHT or DIR_RIGHT) -> 19
                brightMask == DIR_RIGHT -> 33
                brightMask == DIR_STRAIGHT -> 32
                else -> 4
            }
            DIR_LEFT or DIR_RIGHT -> when {
                brightMask == (DIR_LEFT or DIR_RIGHT) -> 21
                brightMask == DIR_LEFT -> 34
                brightMask == DIR_RIGHT -> 35
                else -> 6
            }
            DIR_STRAIGHT or DIR_LEFT or DIR_RIGHT -> when {
                brightMask == (DIR_STRAIGHT or DIR_LEFT or DIR_RIGHT) -> 22
                brightMask == DIR_LEFT -> 37
                brightMask == DIR_RIGHT -> 38
                brightMask == DIR_STRAIGHT -> 36
                else -> 7
            }
            DIR_STRAIGHT or DIR_UTURN -> when {
                brightMask == (DIR_STRAIGHT or DIR_UTURN) -> 24
                brightMask == DIR_STRAIGHT -> 39
                brightMask == DIR_UTURN -> 40
                else -> 9
            }
            DIR_LEFT or DIR_UTURN -> when {
                brightMask == (DIR_LEFT or DIR_UTURN) -> 26
                brightMask == DIR_LEFT -> 43
                brightMask == DIR_UTURN -> 44
                else -> 11
            }
            DIR_RIGHT or DIR_UTURN -> when {
                brightMask == (DIR_RIGHT or DIR_UTURN) -> 27
                brightMask == DIR_RIGHT -> 74
                brightMask == DIR_UTURN -> 75
                else -> 50
            }
            else -> if (maskAnyBright) 15 else 0
        }
    }

    /**
     * Maps Baidu 22.2.1 Constants.MapMatchRoadLevel to E02 SpeedLimitInfo.ROAD_*.
     */
    fun mapBaiduRoadLevelToE02RoadType(roadLevel: Int): Int = when (roadLevel) {
        0 -> 0 // ROAD_HIGH_SPEED
        1 -> 6 // ROAD_EXPRESS
        2 -> 1 // ROAD_NATION
        3 -> 2 // ROAD_PROV
        4 -> 3 // ROAD_COUNTY
        5 -> 4 // ROAD_TOWN
        7 -> 8 // ROAD_SECONDARY
        else -> 9 // ROAD_NOMAL
    }

    private val distanceNumberRegex = Regex("""(\d+(?:\.\d+)?)""")

    /**
     * Converts Baidu formatted distance strings (e.g. "29.1公里", "1.5km", "350米", "800")
     * into integer meters required by ECARX PoiInfo.setDistance(int).
     */
    fun parseBaiduDistanceToMeters(raw: String?): Int {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0
        val value = distanceNumberRegex.find(text)?.groupValues?.get(1)?.toDoubleOrNull() ?: return 0
        val isKm = text.contains("公里") || text.contains("km", ignoreCase = true)
        return Math.round(if (isKm) value * 1000.0 else value).toInt()
    }
}
