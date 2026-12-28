package com.personal.fitcoach.domain.sync

/**
 * Two activities of the same type are duplicates when they overlap by more than 80 % of the
 * shorter one. When this happens across sources, the Samsung Health one is kept.
 */
object ActivityDedup {
    const val OVERLAP_RATIO = 0.8

    fun isDuplicate(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean {
        val overlap = minOf(aEnd, bEnd) - maxOf(aStart, bStart)
        if (overlap <= 0L) return false
        val shorter = minOf(aEnd - aStart, bEnd - bStart)
        if (shorter <= 0L) return false
        return overlap.toDouble() > OVERLAP_RATIO * shorter.toDouble()
    }
}
