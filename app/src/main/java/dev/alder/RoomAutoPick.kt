package dev.alder

/**
 * Which cut the room's film should be, scored on the host's TV in the lobby (wire level 5). A cut is a length and frame rate
 * every copy of it shares ([RoomTiming.matches]); each TV plays its own best copy of the room's cut ([RoomSpeed]).
 */
internal object RoomAutoPick {
    /** One cut a TV can play, and how its line carries it ([RoomSpeed.FITS], [RoomSpeed.UNKNOWN] or [RoomSpeed.SLOW]). */
    data class Cut(val timing: RoomTiming, val fit: Int)

    /**
     * The cut to switch to, or null to stay on [current]. [host]: the host's own cuts in its rank order. [guests]: each guest in
     * the room and the cuts it said it can play, null for one that said nothing (an older TV, or one still checking), which
     * counts as having [current] alone. [holding]: guests that can already play (file ready or Ready).
     *
     * Nobody who can play is dropped: every holding guest has the new cut. More guests must have it than have [current],
     * strictly, so a switch can never be undone by the next. Then more guests it fits, then the host's own rank.
     */
    fun choose(current: RoomTiming, host: List<Cut>, guests: Map<Long, List<Cut>?>, holding: Set<Long>): RoomTiming? {
        fun has(member: Long, cut: RoomTiming) = guests[member]?.any { it.timing.matches(cut) } ?: cut.matches(current)
        fun covered(cut: RoomTiming) = guests.keys.count { has(it, cut) }
        fun fits(cut: RoomTiming) = guests.values.count { list -> list.orEmpty().any { it.timing.matches(cut) && it.fit == RoomSpeed.FITS } }
        val now = covered(current)
        var best: RoomTiming? = null
        var score = Triple(now, -1, 0)
        for ((rank, cut) in host.withIndex()) {
            val t = cut.timing
            if (t.matches(current) || holding.any { !has(it, t) }) continue
            val next = Triple(covered(t), fits(t), -rank)
            if (next.first > now && compareValuesBy(next, score, { it.first }, { it.second }, { it.third }) > 0) {
                best = t
                score = next
            }
        }
        return best
    }
}
