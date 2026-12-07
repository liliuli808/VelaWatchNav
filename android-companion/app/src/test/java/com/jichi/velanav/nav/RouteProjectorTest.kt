package com.jichi.velanav.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteProjectorTest {

    @Test
    fun enuProjectionAndWindowPacketBudget() {
        val projector = RouteProjector()
        // 构造一条向正北延伸 1.5km、每 10m 一个点的密集轨迹（共 151 点）
        val baseLat = 39.980000
        val baseLng = 116.310000
        val degPer10m = 10.0 / 111319.49
        val route = (0..150).map { i ->
            val wiggleLng = if (i % 20 == 10) 0.00012 else 0.0
            GeoPoint(baseLat + i * degPer10m, baseLng + wiggleLng)
        }
        projector.setRoute(route)

        // 首次定位应生成窗口，且抽稀后 <= 45 点，JSON 严格 < 1024 字节
        val start = route[10]
        val win1 = projector.updatePosition(start)
        assertNotNull(win1)
        assertTrue("Expected <= 45 points, got ${win1!!.points.size}", win1.points.size <= 45)
        val jsonBytes = win1.toWireJsonString().toByteArray(Charsets.UTF_8).size
        assertTrue("Expected < 1024 bytes, got $jsonBytes", jsonBytes < 1024)

        // 移动 50m (< 150m 阈值) 不应重复下发 ROUTE_WIN，仅计算相对偏移 oy ≈ +50m
        val moved50 = route[15]
        assertNull(projector.updatePosition(moved50))
        val (_, oy) = projector.computeOffset(moved50)
        assertTrue("Expected oy around 50m, got $oy", oy in 45..55)

        // 移动 160m (>= 150m 阈值) 触发新窗口切片
        val moved160 = route[26]
        val win2 = projector.updatePosition(moved160)
        assertNotNull(win2)
    }

    @Test
    fun circularHeadingLowPassCrossesNorthCleanly() {
        val next = HeadingFusion.lowPassAngle(355f, 5f, 0.25f)
        // 从 355° 向 5°（顺时针 +10°）低通 0.25 应为 357.5°
        assertEquals(357.5f, next, 0.1f)
        assertEquals(10, HeadingFusion.angularDelta(355, 5))
    }
}
