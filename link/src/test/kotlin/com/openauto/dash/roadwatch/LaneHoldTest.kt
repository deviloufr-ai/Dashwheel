package com.openauto.dash.roadwatch

import org.junit.Test
import org.junit.Assert.assertEquals

class LaneHoldTest {
    /** Seen at [x] since 0, until [LaneHold.SETTLE_MS]: past the time a new one's place is followed at once. */
    private fun LaneHold.settled(x: Float, stands: Boolean) { for (t in 0..LaneHold.SETTLE_MS step 100) update(listOf(car(1, x)), t, { stands }) }

    private fun car(id: Int, x: Float, z: Float = 30f) = Thing(ThingKind.CAR, x, z, id = id)

    @Test
    fun aHopIsNotDrawnALaneChangeIsLate() {
        val hold = LaneHold()
        val o = LaneHold.SETTLE_MS
        hold.settled(0f, false)
        // A frame a lane over, then back: never drawn there.
        assertEquals(0f, hold.update(listOf(car(1, 3.5f)), o + 100, { false })[0].x, 0f)
        assertEquals(0f, hold.update(listOf(car(1, 0f)), o + 200, { false })[0].x, 0f)
        // Over there for good: drawn there once it has been away a while.
        val m = LaneHold.MOVING_MS
        assertEquals(0f, hold.update(listOf(car(1, 3.5f)), o + 300, { false })[0].x, 0f)
        assertEquals(0f, hold.update(listOf(car(1, 3.5f)), o + 100 + m, { false })[0].x, 0f)
        assertEquals(3.5f, hold.update(listOf(car(1, 3.5f)), o + 300 + m, { false })[0].x, 0f)
    }

    @Test
    fun aParkedCarWaitsLongerAndARenumberedOneKeepsItsPlace() {
        val hold = LaneHold()
        val o = LaneHold.SETTLE_MS
        hold.settled(4.7f, true)
        assertEquals(4.7f, hold.update(listOf(car(1, 8.2f)), o + 100, { true })[0].x, 0f)
        val s = LaneHold.STANDING_MS
        assertEquals(4.7f, hold.update(listOf(car(1, 8.2f)), o + LaneHold.MOVING_MS, { true })[0].x, 0f)
        assertEquals(8.2f, hold.update(listOf(car(1, 8.2f)), o + s + 100, { true })[0].x, 0f)
        // Lost, found again as 2 a lane over: keeps its place.
        hold.update(listOf(car(3, 0f, 50f)), o + s + 200, { false })
        val found = hold.update(listOf(car(2, 6.5f)), o + s + 300, { true })[0]
        assertEquals(8.2f, found.x, 0f)
        assertEquals(1, found.id)
        assertEquals(2, hold.tracked(1))
        // And 1 is back: two cars, two numbers.
        val both = hold.update(listOf(car(2, 6.5f), car(1, 0f, 80f)), o + s + 400, { true }).map { it.id }
        assertEquals(both.size, both.toSet().size)
    }

    @Test
    fun aStandingOneInTheCarsLaneGoesToTheRightKerbSoon() {
        val hold = LaneHold().apply { settled(0f, true) }
        val o = LaneHold.SETTLE_MS
        // Told to be parked at the right kerb: there once the word has held as long as a new one's, not a parked car's wait.
        assertEquals(0f, hold.update(listOf(car(1, 2.95f)), o + 100, { true })[0].x, 0f)
        assertEquals(2.95f, hold.update(listOf(car(1, 2.95f)), o + 100 + LaneHold.SETTLING_MS, { true })[0].x, 0f)
        // Back into the lane it waits as any standing one does.
        assertEquals(2.95f, hold.update(listOf(car(1, 0f)), o + 600 + LaneHold.SETTLING_MS, { true })[0].x, 0f)
    }

    @Test
    fun aVehicleMissedForAFrameIsDrawnOnAndKeepsItsShape() {
        val hold = LaneHold()
        val o = LaneHold.SETTLE_MS
        hold.settled(0f, false)
        // Missed for a frame: still drawn, where it was.
        assertEquals(listOf(1), hold.update(emptyList(), o + 100, { false }).map { it.id })
        // Gone for longer: no more.
        assertEquals(emptyList<Int>(), hold.update(emptyList(), o + 400, { false }).map { it.id })
        // Seen as a van for a frame: still drawn a car.
        val again = LaneHold()
        again.settled(0f, false)
        assertEquals(ThingKind.CAR, again.update(listOf(car(1, 0f).copy(kind = ThingKind.VAN)), o + 100, { false })[0].kind)
    }

    @Test
    fun aNewOneFarOffIsDrawnOnceSettledANearOneAtOnce() {
        val hold = LaneHold()
        val far = LaneHold.APPEAR_BEYOND_M + 20f
        assertEquals(listOf(2), hold.update(listOf(car(1, 0f, far), car(2, 0f, 10f)), 0, { false }).map { it.id })
        assertEquals(listOf(1, 2), hold.update(listOf(car(1, 0f, far), car(2, 0f, 10f)), LaneHold.APPEAR_MS, { false }).map { it.id })
    }

    @Test
    fun oneSeenToComeTakesItsLaneAtOnce() {
        val hold = LaneHold().apply { settled(-6.4f, false) }
        val o = LaneHold.SETTLE_MS
        // Drawn at the kerb until it was told to come: gone in a second or two, it does not wait a lane change out.
        hold.update(listOf(car(1, -3.5f)), o + 100, { false }, setOf(1))
        assertEquals(-3.5f, hold.update(listOf(car(1, -3.5f)), o + 100 + LaneHold.SETTLING_MS, { false }, setOf(1))[0].x, 0f)
    }

    @Test
    fun inTheOtherWaysLaneANewOneIsDrawnSoonerAndKeepsItsPlaceMeanwhile() {
        val hold = LaneHold()
        val far = LaneHold.EARLY_BEYOND_M + 5f
        val lane = -RoadPicture.LANE_M
        assertEquals(emptyList<Thing>(), hold.update(listOf(car(1, lane, far), car(2, 0f, far)), 0, { false }))
        // The one in the car's own lane waits on.
        assertEquals(listOf(1), hold.update(listOf(car(1, lane, far), car(2, 0f, far)), LaneHold.APPEAR_COMING_MS, { false }).map { it.id })
        // Its place shakes out to the kerb, and it nears to where its pace is told: drawn on, where it was.
        assertEquals(lane, hold.update(listOf(car(1, lane * 2.5f, far - 10f)), LaneHold.APPEAR_COMING_MS + 400, { false }).single().x)
    }

    @Test
    fun nearEnoughToBeToldOnlyOneToldToComeIsDrawnSooner() {
        val hold = LaneHold()
        val near = LaneHold.EARLY_BEYOND_M - 10f
        val lane = -RoadPicture.LANE_M
        val both = listOf(car(1, lane, near), car(2, lane, near))
        hold.update(both, 0, { false })
        // In the other way's lane and not yet told to come or stand (most such are parked on the left): it waits its second out.
        assertEquals(listOf(2), hold.update(both, LaneHold.APPEAR_COMING_MS, { false }, setOf(2)).map { it.id })
        assertEquals(listOf(1, 2), hold.update(both, LaneHold.APPEAR_MS, { false }, setOf(2)).map { it.id })
    }

    @Test
    fun farOffOnlyTheVehicleAheadIsDrawn() {
        val hold = LaneHold()
        val far = LaneHold.FAR_M + 5f
        val t = LaneHold.APPEAR_MS
        hold.update(listOf(car(1, -6.4f, far), car(2, 0f, far).copy(lead = true)), 0, { false })
        // Where across the road one that far is, is a guess: the one ahead is in the car's lane.
        assertEquals(listOf(2), hold.update(listOf(car(1, -6.4f, far), car(2, 0f, far).copy(lead = true)), t, { false }).map { it.id })
        // Nearer by less than its distance shakes, it stays out; well nearer, it is drawn.
        assertEquals(listOf(2), hold.update(listOf(car(1, -6.4f, LaneHold.FAR_M - 2f), car(2, 0f, far).copy(lead = true)), t + 100, { false }).map { it.id })
        assertEquals(listOf(1, 2), hold.update(listOf(car(1, -6.4f, LaneHold.FAR_M - 12f), car(2, 0f, far).copy(lead = true)), t + 200, { false }).map { it.id })
    }
}
