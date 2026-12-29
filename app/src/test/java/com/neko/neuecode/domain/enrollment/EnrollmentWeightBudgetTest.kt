package com.neko.neuecode.domain.enrollment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EnrollmentWeightBudgetTest {

    @Test
    fun allocatable_isAssignedPlusRemaining() {
        val budget = EnrollmentWeightBudget(assigned = 20, remaining = 30)
        assertEquals(50, budget.allocatable)
    }

    @Test
    fun check_rejectsBelowMinimumAndAboveMaximum() {
        val budget = EnrollmentWeightBudget(assigned = 0, remaining = 100)
        assertNotNull(budget.check(4, previousWeight = null))
        assertNotNull(budget.check(10000, previousWeight = null))
        assertNull(budget.check(5, previousWeight = null))
    }

    @Test
    fun check_accountsForPreviousWeightOfCourse() {
        val budget = EnrollmentWeightBudget(assigned = 40, remaining = 10)
        // 改投这门课：40 - 10 + 25 = 55 > 50（可分配 50）
        assertNotNull(budget.check(25, previousWeight = 10))
        // 40 - 10 + 15 = 45 <= 50
        assertNull(budget.check(15, previousWeight = 10))
    }

    @Test
    fun unknownRemaining_onlyValidatesRange() {
        val budget = EnrollmentWeightBudget(assigned = 40, remaining = null)
        assertNull(budget.allocatable)
        assertNull(budget.check(9999, previousWeight = 10))
    }
}
