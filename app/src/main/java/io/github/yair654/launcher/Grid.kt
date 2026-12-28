package io.github.yair654.launcher

import kotlin.math.abs

/**
 * Where something sits on a page, in HALF cells: a normal icon is 2 by 2, and an icon between two
 * columns has an odd x. All of the placing rules are here, with nothing from Android in them, so
 * they can be tested on their own.
 */
data class Box(val id: Long, val x: Int, val y: Int, val w: Int, val h: Int) {
    fun hits(o: Box) = x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h

    fun inside(cols: Int, rows: Int) =
        x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= cols * 2 && y + h <= rows * 2
}

object Grid {
    fun isFree(all: List<Box>, b: Box, cols: Int, rows: Int) =
        b.inside(cols, rows) && all.none { it.id != b.id && it.hits(b) }

    /**
     * The free place nearest to (x, y) for something w by h. step 2 keeps it on whole cells counted
     * from (x, y)'s own offset.
     */
    fun nearest(
        all: List<Box>,
        id: Long,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        cols: Int,
        rows: Int,
        step: Int,
    ): Box? {
        var best: Box? = null
        var bestD = Int.MAX_VALUE
        for (ty in 0..rows * 2 - h) {
            if (step == 2 && (ty - y) % 2 != 0) continue
            for (tx in 0..cols * 2 - w) {
                if (step == 2 && (tx - x) % 2 != 0) continue
                val d = (tx - x) * (tx - x) + (ty - y) * (ty - y)
                if (d >= bestD) continue
                val b = Box(id, tx, ty, w, h)
                if (isFree(all, b, cols, rows)) {
                    best = b
                    bestD = d
                }
            }
        }
        return best
    }

    /** First free place reading from the top left, on whole cells, and only then on half ones. */
    fun first(all: List<Box>, id: Long, w: Int, h: Int, cols: Int, rows: Int): Box? {
        for (step in listOf(2, 1)) for (y in 0..rows * 2 - h step step) for (x in
            0..cols * 2 - w step step) {
            val b = Box(id, x, y, w, h)
            if (isFree(all, b, cols, rows)) return b
        }
        return null
    }

    /**
     * Puts b where it is asked to go and moves what is in the way to the nearest free places.
     * Answers the new places of everything that moved (b first), or null when they can't all fit.
     * Things in the way move by whole cells when that works, so dropping one icon on another never
     * leaves a neighbor half a cell off by accident.
     */
    fun push(all: List<Box>, b: Box, cols: Int, rows: Int): List<Box>? {
        if (!b.inside(cols, rows)) return null
        val others = all.filter { it.id != b.id }
        val inWay =
            others
                .filter { it.hits(b) }
                .sortedWith(
                    compareByDescending<Box> { it.w * it.h }
                        .thenBy { abs(it.x - b.x) + abs(it.y - b.y) }
                )
        val settled = (others - inWay.toSet() + b).toMutableList()
        val moved = mutableListOf(b)
        for (o in inWay) {
            val to =
                nearest(settled, o.id, o.x, o.y, o.w, o.h, cols, rows, 2)
                    ?: nearest(settled, o.id, o.x, o.y, o.w, o.h, cols, rows, 1)
                    ?: return null
            settled += to
            moved += to
        }
        return moved
    }

    /**
     * What no longer fits a page after its grid changed, or lies under something else. Bigger
     * things keep their place first.
     */
    fun misfits(all: List<Box>, cols: Int, rows: Int, overlapOk: Boolean): List<Box> {
        val kept = mutableListOf<Box>()
        val out = mutableListOf<Box>()
        for (b in all.sortedByDescending { it.w * it.h }) if (
            b.inside(cols, rows) && (overlapOk || kept.none { it.hits(b) })
        )
            kept += b
        else out += b
        return out
    }
}
