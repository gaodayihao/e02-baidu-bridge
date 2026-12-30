package com.e02.baidubridge.core.mapper

import com.e02.baidubridge.core.protocol.BaiduProtocolCodec
import com.e02.baidubridge.core.protocol.LaneDirection
import com.e02.baidubridge.core.protocol.LaneItem
import com.e02.baidubridge.core.protocol.LaneTypeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class E02NavMapperTest {

    @Test
    fun mapsCommonTurnKindsAndStraightOverride() {
        assertEquals(E02NavMapper.E02_TURN_ALONG_STRAIGHT, E02NavMapper.mapTurnKindToE02TurnId(3, isStraight = true))
        assertEquals(E02NavMapper.E02_TURN_FRONT, E02NavMapper.mapTurnKindToE02TurnId(1))
        assertEquals(E02NavMapper.E02_TURN_RIGHT, E02NavMapper.mapTurnKindToE02TurnId(3))
        assertEquals(E02NavMapper.E02_TURN_BACK, E02NavMapper.mapTurnKindToE02TurnId(5))
        assertEquals(E02NavMapper.E02_TURN_LEFT, E02NavMapper.mapTurnKindToE02TurnId(7))
        assertEquals(E02NavMapper.E02_TURN_RING, E02NavMapper.mapTurnKindToE02TurnId(9))
        assertEquals(E02NavMapper.E02_TURN_RING_OUT, E02NavMapper.mapTurnKindToE02TurnId(10))
        assertEquals(E02NavMapper.E02_TURN_DEST, E02NavMapper.mapTurnKindToE02TurnId(19))
        assertEquals(E02NavMapper.E02_TURN_ALONG_STRAIGHT, E02NavMapper.mapTurnKindToE02TurnId(50))
        assertEquals(E02NavMapper.E02_TURN_FRONT, E02NavMapper.mapTurnKindToE02TurnId(999))
    }

    @Test
    fun mapsSingleAndCombinedLanesWithHighlightState() {
        val straightDim = LaneItem(directionList = listOf(LaneDirection(1, 0)))
        val straightBright = LaneItem(directionList = listOf(LaneDirection(1, 1)))
        assertEquals(0, E02NavMapper.mapLaneItemToE02LaneIcon(straightDim))
        assertEquals(15, E02NavMapper.mapLaneItemToE02LaneIcon(straightBright))

        val leftBright = LaneItem(directionList = listOf(LaneDirection(2, 1)))
        assertEquals(16, E02NavMapper.mapLaneItemToE02LaneIcon(leftBright))

        val straightLeftBrightLeft = LaneItem(
            directionList = listOf(LaneDirection(1, 0), LaneDirection(2, 1)),
        )
        assertEquals(31, E02NavMapper.mapLaneItemToE02LaneIcon(straightLeftBrightLeft))

        val straightRightBrightBoth = LaneItem(
            directionList = listOf(LaneDirection(1, 1), LaneDirection(3, 1)),
        )
        assertEquals(19, E02NavMapper.mapLaneItemToE02LaneIcon(straightRightBrightBoth))

        val leftUturnDim = LaneItem(
            directionList = listOf(LaneDirection(2, 0), LaneDirection(4, 0)),
        )
        assertEquals(11, E02NavMapper.mapLaneItemToE02LaneIcon(leftUturnDim))
    }

    @Test
    fun mapsSlopingDirectionsRightBackImpossibleAndSpecialLaneTypes() {
        // 5=LEFT_SLOPING, 6=RIGHT_SLOPING, 7=RIGHT_BACK
        assertEquals(16, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(directionList = listOf(LaneDirection(5, 1)))))
        assertEquals(18, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(directionList = listOf(LaneDirection(6, 1)))))
        assertEquals(20, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(directionList = listOf(LaneDirection(7, 1)))))
        // Right + RightBack(u-turn)
        assertEquals(74, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(directionList = listOf(LaneDirection(3, 1), LaneDirection(7, 0)))))
        // validType=2 (LANE_VALID_IMPOSSIBLE) stays dark
        assertEquals(0, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(directionList = listOf(LaneDirection(1, 2)))))
        // Special lane types (BUS / AVAILABLE / HOV / TIDAL)
        assertEquals(54, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(laneTypeInfo = LaneTypeInfo(2), directionList = listOf(LaneDirection(1, 0)))))
        assertEquals(61, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(laneTypeInfo = LaneTypeInfo(3), directionList = listOf(LaneDirection(1, 1)))))
        assertEquals(62, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(laneTypeInfo = LaneTypeInfo(4))))
        assertEquals(102, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(laneTypeInfo = LaneTypeInfo(5), directionList = listOf(LaneDirection(1, 0)))))
        assertEquals(101, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(laneTypeInfo = LaneTypeInfo(5), directionList = listOf(LaneDirection(1, 1)))))
        assertEquals(95, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(laneTypeInfo = LaneTypeInfo(6), directionList = listOf(LaneDirection(1, 1)))))
        assertEquals(98, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(laneTypeInfo = LaneTypeInfo(7), directionList = listOf(LaneDirection(1, 0)))))
        assertEquals(100, E02NavMapper.mapLaneItemToE02LaneIcon(LaneItem(laneTypeInfo = LaneTypeInfo(8), directionList = listOf(LaneDirection(1, 1)))))
    }

    @Test
    fun parsesSpeedLimitInfoJson() {
        val codec = BaiduProtocolCodec()
        val info = codec.parseSpeedLimitInfo("""{"currentSpeed":94,"limitSpeed":80,"overSpeed":false}""")
        assertNotNull(info)
        assertEquals(94, info!!.currentSpeed)
        assertEquals(80, info.limitSpeed)
        assertFalse(info.overSpeed)
    }

    @Test
    fun parsesBaiduDistanceStringsToMeters() {
        assertEquals(29100, E02NavMapper.parseBaiduDistanceToMeters("29.1公里"))
        assertEquals(1500, E02NavMapper.parseBaiduDistanceToMeters("1.5km"))
        assertEquals(1500, E02NavMapper.parseBaiduDistanceToMeters("1.5 KM"))
        assertEquals(350, E02NavMapper.parseBaiduDistanceToMeters("350米"))
        assertEquals(800, E02NavMapper.parseBaiduDistanceToMeters("800"))
        assertEquals(0, E02NavMapper.parseBaiduDistanceToMeters(""))
        assertEquals(0, E02NavMapper.parseBaiduDistanceToMeters(null))
        assertEquals(0, E02NavMapper.parseBaiduDistanceToMeters("未知"))
    }
}
