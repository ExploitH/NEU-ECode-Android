package com.neko.neuecode.ui.screen.enrollment

import com.neko.neuecode.domain.enrollment.EnrollmentBatchMode
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedCourse
import com.neko.neuecode.domain.enrollment.EnrollmentSessionMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnrollmentWeightTotalTest {
    private val meta = EnrollmentSessionMeta(batchId = "B1", batchName = "选修课初选", mode = EnrollmentBatchMode.WEIGHT)
    private fun course(id: String, w: Int) =
        EnrollmentSelectedCourse(clazzId = id, name = id, clazzType = "XGKC", weight = w, batchId = "B1", secretVal = "s")

    private val settled = EnrollmentUiState(
        session = meta.copy(remainingWeight = 0),
        selected = listOf(course("A", 35), course("B", 70)),
        selectedLoaded = true,
    )

    @Test
    fun settledState_totalIsSelectedPlusRemaining() {
        assertEquals(105, settled.settledWeightTotal)
    }

    @Test
    fun withdrawInFlight_doesNotRecomputeTotalFromHalfUpdatedState() {
        // 退选后剩余已经 +35，已选还没回读：不得算出 140。
        val half = settled.copy(session = meta.copy(remainingWeight = 35))
        assertNull(half.copy(writing = true).settledWeightTotal)
        assertNull(half.copy(loadingSelected = true).settledWeightTotal)
        assertNull(half.copy(weightRefreshing = true).settledWeightTotal)
        // 两边都回读完：35 + 70 = 105。
        assertEquals(105, half.copy(selected = listOf(course("B", 70))).settledWeightTotal)
    }

    @Test
    fun unknownRemaining_hasNoTotal() {
        assertNull(settled.copy(session = meta).settledWeightTotal)
        assertNull(settled.copy(selectedLoaded = false).settledWeightTotal)
    }
}
