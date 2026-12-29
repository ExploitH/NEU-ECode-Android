package com.neko.neuecode.ui.screen.enrollment

import com.neko.neuecode.domain.enrollment.EnrollmentCourse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnrollmentCourseFilterTest {
    private val hot = EnrollmentCourse(clazzId = "H", name = "智能医学", bidCount = 17, capacity = 10)
    private val cold = EnrollmentCourse(clazzId = "C", name = "电影鉴赏", bidCount = 2, capacity = 40)
    private val clash = EnrollmentCourse(clazzId = "X", name = "冲突课", bidCount = 5, capacity = 10, conflict = true)
    private val unknown = EnrollmentCourse(clazzId = "U", name = "没人数")
    private val base = EnrollmentUiState(courses = listOf(cold, hot, clash, unknown))

    @Test
    fun oversubscribed_onlyWhenBidsExceedCapacity() {
        assertTrue(hot.oversubscribed)
        assertFalse(cold.oversubscribed)
        assertFalse(unknown.oversubscribed)
        assertFalse(EnrollmentCourse(clazzId = "E", name = "刚好满", bidCount = 10, capacity = 10).oversubscribed)
    }

    @Test
    fun sortByHeat_putsUnknownLast() {
        assertEquals(listOf("H", "X", "C", "U"), base.copy(sort = EnrollmentSort.HOT_FIRST).visibleCourses.map { it.clazzId })
        assertEquals(listOf("C", "X", "H", "U"), base.copy(sort = EnrollmentSort.COLD_FIRST).visibleCourses.map { it.clazzId })
    }

    @Test
    fun filters_combineWithSearch() {
        val s = base.copy(hideConflict = true, hideOversubscribed = true)
        assertEquals(listOf("C", "U"), s.visibleCourses.map { it.clazzId })
        assertEquals(listOf("C"), s.copy(search = "电影").visibleCourses.map { it.clazzId })
        assertTrue(s.filtersActive)
        assertFalse(base.filtersActive)
    }
}
