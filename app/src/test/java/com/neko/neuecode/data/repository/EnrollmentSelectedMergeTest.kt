package com.neko.neuecode.data.repository

import com.neko.neuecode.domain.enrollment.EnrollmentSelectedCourse
import org.junit.Assert.assertEquals
import org.junit.Test

class EnrollmentSelectedMergeTest {
    @Test
    fun fillStatsFrom_keepsOwnValues_andFillsMissingOnes() {
        val kept = EnrollmentSelectedCourse(clazzId = "C1", name = "A", weight = 35, capacity = 104)
        val dup = EnrollmentSelectedCourse(clazzId = "C1", name = "A", bidCount = 35, capacity = 99, timeText = "周二 3-4节 1-8周")
        val merged = kept.fillStatsFrom(dup)
        assertEquals(35, merged.bidCount)
        assertEquals(104, merged.capacity)
        assertEquals("周二 3-4节 1-8周", merged.timeText)
        assertEquals(35, merged.weight)
    }
}
