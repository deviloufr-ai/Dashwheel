package com.openauto.dash.roadwatch

import kotlin.math.abs

/**
 * The last word on how a drawn vehicle is shown, the same for every screen. [RoadComposer] puts each vehicle in a
 * lane's middle or at the kerb, facing the car or not, frame by frame, and that word shakes: over 8 clips (2026-12-09,
 * YOLOX-M), per 1000 drawn vehicle-frames, 2 went a lane over and back within 1.5 s, 3 turned round and back, and 2
 * near ones vanished to come back under a new number. Here a vehicle keeps its place and way round until the new one
 * has held a while, keeps its number and shape when the tracker renumbers it, is drawn on through a missed frame, and
 * far off is drawn only once its place has settled a little. After: 0.3 hops, 0.5 turns, 0.1 vanishings; drawn in the
 * wrong place 13.2 % -> 12.0 % (over all 26 clips with the older boxes 14.3 % -> 12.4 %).
 */
class LaneHold {
    private class Held(var x: Float, var since: Long, var seen: Long, var last: Thing, val shown: Int) {
        val born = seen
        var kind = last.kind
        var kindSince = seen
        var oncoming = last.oncoming
        var oncomingSince = seen
        /** Too far to say where across the road it is ([FAR_M]): not drawn. */
        var far = last.z > FAR_M && !last.lead
        /** Drawn already, its wait not yet over ([soon], or first seen near). */
        var early = false
        /** Followed [APPEAR_COMING_MS] and in the lane next on the car's left, where the other way's traffic comes. */
        fun soon(now: Long) = now - born >= APPEAR_COMING_MS && x in -1.5f * RoadPicture.LANE_M..-1f
    }

    private val held = HashMap<Int, Held>()

    /**
     * [things] as composed at [now] (ms); [stands]: whether a vehicle stands still on the road (parked, queued).
     * [comes]: those seen to come towards the car; such a one is gone in a second or two, and waits no longer than a new one.
     */
    fun update(things: List<Thing>, now: Long, stands: (Int) -> Boolean, comes: Set<Int> = emptySet()): List<Thing> {
        val ids = things.mapTo(HashSet()) { it.id }
        val out = things.map { t ->
            if (!t.kind.vehicle || t.id == 0) return@map t
            val h = held[t.id] ?: held.entries.firstOrNull { (id, o) ->
                // Lost and found again: where a vehicle was a moment ago and is no more. Over 8 clips 3 in 4 of the near
                // vehicles that vanished came back so, a frame later, under a new number.
                id !in ids && now - o.seen < RELINK_MS && abs(o.x - t.x) < RoadPicture.LANE_M * 0.6f && abs(o.last.z - t.z) < 0.2f * t.z + 2f
            }?.let { held.remove(it.key) } ?: Held(t.x, now, now, t, shownFor(t.id))
            held[t.id] = h
            h.seen = now
            h.last = t
            // In the other way's lane it is drawn sooner: one that comes is gone in two seconds, and the full wait showed
            // it at 49 m where it was first followed at 81 (44 drives, 2026-12-11; so, at 60 m). It keeps its place until
            // the wait is over: its first words shake, and drawn as they came it went to and fro between lane and kerb.
            val young = now - h.born < APPEAR_MS && t.z > APPEAR_BEYOND_M
            // Not one near enough for its pace to be told that is not told to come: most such are parked on the left,
            // put in that lane until told to stand, and jumped to the kerb when the wait was over (48 of 560 jumps, 54 drives).
            if (young && h.soon(now) && (t.z > EARLY_BEYOND_M || t.id in comes)) h.early = true
            val early = young && h.early
            if (early) h.since = now
            else if (abs(t.x - h.x) < MOVED_M) { h.x = t.x; h.since = now }
            // Timed from when it left its place, not from its last new word: one that flickers between two new places (a
            // lane's middle and the next) still moves once it has been away long enough. A new one, its place still being
            // worked out (whether it stands, which side), waits less.
            else if (now - h.since >= when {
                    now - h.born < SETTLE_MS || t.id in comes -> SETTLING_MS
                    // Out of the car's lane to the right kerb a standing one waits no longer than a new one: the kerb's word
                    // has a hold of its own ([RoadComposer]: once there it stays), and a parked car kept in the car's lane
                    // was drawn in the car's way until passed, 5 m off at the last (clip 20261210-083832 at 35 s).
                    stands(t.id) -> if (abs(h.x) < RoadPicture.LANE_M / 2 && t.x > RoadPicture.LANE_M / 2) SETTLING_MS else STANDING_MS
                    else -> MOVING_MS
                }) { h.x = t.x; h.since = now }
            // A car seen as a van for a frame or two keeps its shape.
            if (t.kind == h.kind || now - h.born < SETTLE_MS) h.kindSince = now
            else if (now - h.kindSince >= KIND_MS) { h.kind = t.kind; h.kindSince = now }
            // Nor does it turn round for a frame or two: over 8 clips one in 340 drawn vehicle-frames faced the other way and back.
            if (t.oncoming == h.oncoming) h.oncomingSince = now
            else if (now - h.oncomingSince >= if (now - h.born < SETTLE_MS || t.id in comes) SETTLING_MS else TURN_MS) { h.oncoming = t.oncoming; h.oncomingSince = now }
            // Far off and new, it is not drawn yet: its first words on where it is shake most, and a car drawn a lane off
            // for a moment that far away tells the driver nothing.
            // Far off its place across the road is a guess: over 38 drives one drawn 75 m and more away was in the right
            // place less than half the time (a car driving ahead stood on the left kerb, facing the car), against 85 %
            // within 15 m. Only the vehicle ahead is drawn that far: it is in the car's lane. (In at one distance and out at
            // another: its distance shakes.)
            if (t.lead || t.z < FAR_M - FAR_BAND_M) h.far = false else if (t.z > FAR_M) h.far = true
            if (h.far) null
            else if (young && !early) null
            // (Once drawn it stays so: one first drawn near, its distance shaking past [APPEAR_BEYOND_M], was gone and back.)
            else t.also { h.early = true }.copy(x = h.x, id = h.shown, kind = h.kind, oncoming = h.oncoming)
        }.filterNotNull()
        // Missed by the detector for a frame: drawn on where it was, rather than gone and back.
        val missed = held.entries.filter { (id, h) -> id !in ids && !h.far && now - h.seen <= COAST_MS && (now - h.born >= APPEAR_MS || h.last.z <= APPEAR_BEYOND_M || h.early) }.map { (_, h) -> h.last.copy(x = h.x, id = h.shown, kind = h.kind, oncoming = h.oncoming) }
        held.entries.removeAll { now - it.value.seen > RELINK_MS }
        return out + missed
    }

    private var spare = SPARE_IDS

    /**
     * The number a vehicle is drawn under: the first the tracker gave it, kept when the tracker gives it a new one. One
     * whose number another carries on (taken for lost, it came back) gets a number of its own: two cars drawn as one
     * swapped places on every frame.
     */
    private fun shownFor(id: Int) = if (held.values.none { it.shown == id }) id else ++spare

    /** The number vehicle [id] is drawn under, or null while it is not followed here. */
    fun shown(id: Int): Int? = held[id]?.shown

    /** The tracker's number of the vehicle drawn as [shown], or null: for the trace, so a drawn row can be scored as its vehicle. */
    fun tracked(shown: Int): Int? = held.entries.firstOrNull { it.value.shown == shown }?.key

    fun reset() = held.clear()

    companion object {
        /** Less than this aside is the same place (lanes are 3.5 m apart): followed at once. */
        const val MOVED_M = 1f
        /** A new place is drawn once held this long, ms: a lane change shows late, a hop not at all. */
        const val MOVING_MS = 1_500L
        /**
         * One that stands: it does not change lanes, so a new place is a new reading of the same one. (54 drives,
         * 2026-12-11: 2.5 s had a parked vehicle slide on 14.6 % of its seconds, 5 s on 10.9 %, 3.5 s between.)
         */
        const val STANDING_MS = 5_000L
        /** A vehicle unseen this long is forgotten; one found near where it was within it is the same. */
        const val RELINK_MS = 1_000L
        /** For this long after it is first drawn, a vehicle's place and way round are still being worked out. */
        const val SETTLE_MS = 1_500L
        /** While new, a new place or way round is drawn once held this long, ms. */
        const val SETTLING_MS = 300L
        /** A new kind is drawn once seen this long, ms. */
        const val KIND_MS = 1_000L
        /** Numbers of its own start above the tracker's. */
        const val SPARE_IDS = 1_000_000
        /** A new vehicle further than this, m, is drawn once it has been followed this long, ms. */
        const val APPEAR_BEYOND_M = 30f
        const val APPEAR_MS = 1_000L
        /** In the other way's lane, once followed this long, ms: three frames, not one frame's ghost. */
        const val APPEAR_COMING_MS = 300L
        /** So soon only beyond this, m, or once told to come: as far as [Oncoming] tells a vehicle's pace (its JUDGE_WITHIN_M). */
        const val EARLY_BEYOND_M = 55f
        /** It is drawn turned round once seen so this long, ms. */
        const val TURN_MS = 700L
        /** One unseen for up to this long, ms, is drawn on where it was (the phone reads a frame each 70 to 120 ms). */
        const val COAST_MS = 250L
        /** A vehicle other than the one ahead is drawn up to this far, m; once out, again from [FAR_BAND_M] nearer. */
        const val FAR_M = 80f
        const val FAR_BAND_M = 10f
    }
}
