package com.personal.fitcoach.domain.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityDedupTest {

    @Test
    fun overlapOfMoreThan80PercentIsDuplicate() {
        assertTrue(ActivityDedup.isDuplicate(0, 1000, 190, 1190))
        assertTrue(ActivityDedup.isDuplicate(0, 1000, 0, 1000))
    }

    @Test
    fun overlapOfExactly80PercentIsNotDuplicate() {
        assertFalse(ActivityDedup.isDuplicate(0, 1000, 200, 1200))
    }

    @Test
    fun noOverlapIsNotDuplicate() {
        assertFalse(ActivityDedup.isDuplicate(0, 1000, 1000, 2000))
        assertFalse(ActivityDedup.isDuplicate(0, 1000, 1500, 2500))
    }

    @Test
    fun shorterActivityIsTheReference() {
        // 10 minute activity inside a 60 minute one: overlap is 100 % of the shorter one.
        assertTrue(ActivityDedup.isDuplicate(0, 3_600_000, 600_000, 1_200_000))
    }
}
