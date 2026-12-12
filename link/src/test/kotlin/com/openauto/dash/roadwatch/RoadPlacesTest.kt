package com.openauto.dash.roadwatch

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** Where the drawn road puts its vehicles: in the map's lanes or at the kerb, never between (clip 20261204-133829). */
class RoadPlacesTest {
    private val band = RoadBand(horizonY = 0.45f, bonnetY = 0.99f)
    private val street = Surroundings(path = listOf(0f, 0f, 0f, 200f), halfWidth = 4.5f)

    /**
     * A car [sideM] aside, standing ([paceMps] 0) or driving towards the car, drawn over 2 s of the car driving at
     * 10 m/s, or slowing from it by [brake] m/s each second.
     */
    private fun drawn(sideM: Float, paceMps: Float = 0f, map: Surroundings? = street, ownMps: Float = 10f, startM: Float = 40f, brake: Float = 0f, oncoming: Boolean = true, curves: LaneCurves? = null, lead: (Int) -> Boolean = { false }): Thing? {
        val c = RoadComposer().also { it.oncomingShown = oncoming }
        var last: RoadPicture? = null
        var z = startM
        for (f in 0..20) {
            val own = ownMps - brake * f / 10f
            if (f > 0) z -= (own + paceMps) / 10f
            // A box as high as a car's tail is (not turned), growing as it nears.
            val s = 0.6f / z
            val car = Detection(Box(0.3f, 0.5f, 0.3f + s, 0.5f + s), VehicleKind.CAR, 0.8f, id = 5)
            last = c.compose(listOf(car), listOf(PlacedVehicle(5, VehicleKind.CAR, z, sideM, lead(f))), emptyList(), band, LaneState(), 0.5f, 60f, 0.5625f, 0.75f, own, own, map, map, false, null, 0f, f * 100L, curves = curves)
        }
        return last!!.things.singleOrNull()
    }

    @Test
    fun aParkedCarIsDrawnAtTheKerbNotInALane() {
        // Parked on a two-way street's left, read 4.8 m aside: at the kerb beyond the other way's lane, facing the car.
        val left = drawn(-4.8f)!!
        assertEquals(-(RoadPicture.LANE_M * 1.5f + RoadComposer.KERB_M), left.x, 0.01f)
        assertTrue(left.oncoming)
        // On the right, where the road has no lane: at the kerb beside the car's own lane, not in a lane of its own.
        assertEquals(RoadPicture.LANE_M * 0.5f + RoadComposer.KERB_M, drawn(3.9f)!!.x, 0.01f)
    }

    @Test
    fun oneStandingRightOfTheLanesMiddleIsParkedUnlessItIsTheVehicleAhead() {
        val kerb = RoadPicture.LANE_M * 0.5f + RoadComposer.KERB_M
        // Standing a metre right of the lane's middle, never the vehicle ahead: parked, not stopped in the car's lane.
        assertEquals(kerb, drawn(1f)!!.x, 0.01f)
        // The same one the warnings hold all along, the driver slowing for it, is stopped in the lane.
        assertEquals(0f, drawn(1f, brake = 2f, lead = { true })!!.x, 0.01f)
        // Driven at without slowing until under three seconds off, the driver means to pass it: parked at the kerb.
        assertEquals(kerb, drawn(1f, lead = { true })!!.x, 0.01f)
        // Dead ahead it stays in the lane even so: nothing says which side of the car's way it stands.
        assertEquals(0f, drawn(0f, lead = { true })!!.x, 0.01f)
        // Parked at the kerb, then taken up by the warnings on a bend: at the kerb still.
        assertEquals(kerb, drawn(2f, lead = { it > 10 })!!.x, 0.01f)
    }

    /** The lane's lines as the lane model followed them, each straight up a picture 320 x 180 at [left] and [right] of its width (null: not seen). */
    private fun lines(left: Float? = null, right: Float? = null) =
        LaneCurves(320, 180, 0f, FloatArray(180) { left?.let { 320 * it } ?: Float.NaN }, FloatArray(180) { right?.let { 320 * it } ?: Float.NaN })

    @Test
    fun standingBeyondTheLanesRightLineItIsParkedThoughItIsStraightAhead() {
        val kerb = RoadPicture.LANE_M * 0.5f + RoadComposer.KERB_M
        // Dead ahead and held by the warnings (the outside of a bend), its foot right of the lane's right line: at the kerb.
        assertEquals(kerb, drawn(0f, curves = lines(right = 0.2f), lead = { true })!!.x, 0.01f)
        // On the car's side of that line it is the vehicle ahead, as with no lines at all.
        assertEquals(0f, drawn(0f, curves = lines(right = 0.9f), lead = { true })!!.x, 0.01f)
        assertEquals(0f, drawn(0f, lead = { true })!!.x, 0.01f)
        // One that comes is not parked, whatever the line says.
        assertEquals(-RoadPicture.LANE_M, drawn(-3.5f, paceMps = 12f, curves = lines(right = 0.2f))!!.x, 0.01f)
    }

    @Test
    fun theLanesLeftLineSaysWhichLaneItIsIn() {
        // Dead ahead and held by the warnings, but left of the lane's left line (round a right-hand bend): the other way's lane.
        assertEquals(-RoadPicture.LANE_M, drawn(0f, curves = lines(left = 0.9f), lead = { true })!!.x, 0.01f)
        // Read 2.6 m to the left, where the other way's lane is, but on the car's side of that line: the car's lane.
        assertEquals(-RoadPicture.LANE_M, drawn(-2.6f)!!.x, 0.01f)
        assertEquals(0f, drawn(-2.6f, curves = lines(left = 0.1f))!!.x, 0.01f)
    }

    @Test
    fun aCarThatComesIsDrawnInTheOtherWaysLane() {
        // Coming at 12 m/s, read anywhere from the line to the kerb: in the middle of the other way's lane.
        for (side in listOf(-2.6f, -3.5f, -4.6f)) assertEquals(-RoadPicture.LANE_M, drawn(side, paceMps = 12f)!!.x, 0.01f)
    }

    @Test
    fun oneThatComesSlowlyStraightAheadIsNotTheVehicleAhead() {
        // A narrow street at 10 m/s, a car coming at 9 m/s dead ahead, taken up by the warnings (as clip 20261130-162724
        // at 15 s): in the other way's lane, facing the car.
        val slow = drawn(0f, paceMps = 9f, startM = 45f, lead = { true })!!
        assertEquals(-RoadPicture.LANE_M, slow.x, 0.01f)
        assertTrue(slow.oncoming)
        // The vehicle ahead, stopped: in the car's lane still, tail on.
        val stopped = drawn(0f, startM = 45f, lead = { true })!!
        assertEquals(0f, stopped.x, 0.01f)
        assertFalse(stopped.oncoming)
    }

    @Test
    fun withoutTheOtherWaysTrafficOneThatComesIsLeftOutAndTheRestIsDrawnAsBefore() {
        // Coming at 12 m/s down the other way's lane: not drawn.
        assertNull(drawn(-3.5f, paceMps = 12f, oncoming = false))
        // Parked on the left facing the car, parked on the right, the vehicle ahead stopped: each as with the other way's traffic.
        assertEquals(drawn(-4.8f)!!, drawn(-4.8f, oncoming = false))
        assertEquals(drawn(3.9f)!!, drawn(3.9f, oncoming = false))
        assertEquals(drawn(0f, startM = 45f, lead = { true })!!, drawn(0f, startM = 45f, oncoming = false, lead = { true }))
        // The vehicle ahead is never left out, whatever it was judged a moment ago; nor one turned across the road.
        assertTrue(RoadComposer.otherWay(Thing(ThingKind.CAR, -3.5f, 30f, oncoming = true, id = 3), setOf(3)))
        assertFalse(RoadComposer.otherWay(Thing(ThingKind.CAR, 0f, 30f, lead = true, id = 3), setOf(3)))
        assertFalse(RoadComposer.otherWay(Thing(ThingKind.CAR, -3.5f, 30f, turn = 1.2f, id = 3), setOf(3)))
    }

    @Test
    fun nothingComesOnTheRightOfTheCarsLane() {
        // A box nearing as fast as one that comes, 3.9 m on the right (it slid along a row of parked cars): at the kerb
        // still, tail on, not coming down the car's own lane.
        val right = drawn(3.9f, paceMps = 12f)!!
        assertEquals(RoadPicture.LANE_M * 0.5f + RoadComposer.KERB_M, right.x, 0.01f)
        assertFalse(right.oncoming)
    }

    @Test
    fun aCarDrivingTheCarsWayOnATwoWayRoadIsInTheCarsLane() {
        // The car ahead round a bend, keeping its distance, its bearing 4 m right of the road as mapped: in the car's
        // lane, not at the kerb nor in a lane of its own on the right. Well left, it overtakes in the other way's lane.
        // (The helper's box is a little wide for a tail: read a half further off and aside than given.)
        assertEquals(0f, drawn(2.7f, paceMps = -10f, startM = 25f)!!.x, 0.01f)
        assertEquals(0f, drawn(-1.3f, paceMps = -10f, startM = 25f)!!.x, 0.01f)
        val overtaking = drawn(-3.6f, paceMps = -10f, startM = 25f)!!
        assertEquals(-RoadPicture.LANE_M, overtaking.x, 0.01f)
        assertFalse(overtaking.oncoming)
    }

    @Test
    fun aStreetSplitRoundAnIslandIsTwoWay() {
        val path = listOf(0f, 0f, 0f, 200f)
        fun beside(x: Float) = SideRoad(listOf(x, -10f, x, 80f), 4.5f)
        // The other way's half 4 m on the left: one street. 9 m off: a dual carriageway. A trunk road's: a dual carriageway.
        assertTrue(Surroundings(path, listOf(beside(-4f)), halfWidth = 4.5f, oneWay = true).splitLeft())
        assertFalse(Surroundings(path, listOf(beside(-9f)), halfWidth = 4.5f, oneWay = true).splitLeft())
        assertFalse(Surroundings(path, listOf(beside(-4f)), halfWidth = 5f, oneWay = true).splitLeft())
        // A road beside on the right, or one that crosses: no.
        assertFalse(Surroundings(path, listOf(beside(4f)), halfWidth = 4.5f, oneWay = true).splitLeft())
        assertFalse(Surroundings(path, listOf(SideRoad(listOf(-30f, 20f, 30f, 20f), 4.5f)), halfWidth = 4.5f, oneWay = true).splitLeft())
        // So a car parked on the left of such a street is at its kerb, not in a second lane of the car's way.
        val split = Surroundings(path, listOf(beside(-4f)), halfWidth = 4.5f, oneWay = true)
        assertEquals(-(RoadPicture.LANE_M * 1.5f + RoadComposer.KERB_M), drawn(-4.8f, map = split)!!.x, 0.01f)
    }

    @Test
    fun aVehicleLeavingThePictureIsGoneAtOnce() {
        val s = SteadyVehicles()
        fun car(x: Float, z: Float) = Thing(ThingKind.CAR, x, z, id = 4)
        for (f in 0..10) s.update(listOf(car(3.5f, 20f - f)), f * 100L)
        // Passed on the right 10 m on: gone with the frame it was lost in, not drawn beside the car for a second.
        assertTrue(s.update(emptyList(), 1_100L).isEmpty())
        // Lost far ahead in the lane, it is kept a moment (the detector doubts every few frames).
        val t = SteadyVehicles()
        for (f in 0..10) t.update(listOf(car(0f, 40f)), f * 100L)
        assertEquals(1, t.update(emptyList(), 1_100L).size)
        // Gone out by the picture's side: at once.
        assertTrue(t.update(emptyList(), 1_200L, left = setOf(4)).isEmpty())
    }

    @Test
    fun theCarAheadIsDrawnHoweverNear() {
        val box = Box(0.3f, 0.3f, 0.7f, 0.95f)
        val car = Detection(box, VehicleKind.CAR, 0.9f, id = 2)
        val placed = DrawnRoad.place(listOf(car), Lead(box, VehicleKind.CAR, 1.2f), band, 0.5f, 60f)
        assertEquals(DrawnRoad.NEAR_M, placed.single().aheadM, 0.001f)
    }

    @Test
    fun theCarsDrawingMovesOnBetweenThePhones() {
        val m = RoadMotion()
        assertNull(m.at(0L))
        m.feed(RoadPicture(listOf(Thing(ThingKind.CAR, 0f, 30f, id = 1)), travelledM = 100f), 0L)
        m.feed(RoadPicture(listOf(Thing(ThingKind.CAR, 0f, 29f, id = 1)), travelledM = 101f), 100L)
        // Nearing at 10 m/s, the car's own 10 m/s on its dashes: 50 ms on, half a metre each.
        val half = m.at(150L)!!
        assertEquals(28.5f, half.things.single().z, 0.05f)
        assertEquals(101.5f, half.travelledM, 0.05f)
        // No further than about a drawing's time past the last.
        assertEquals(m.at(100L + RoadMotion.AHEAD_MS)!!.things.single().z, m.at(5_000L)!!.things.single().z, 0.001f)
    }

    @Test
    fun besideTheCarAVehicleSeenOnEveryOtherFrameIsDrawn() {
        // In the next lane 8 m on, both standing: the square look sees it, the horizon look between (the frame's middle) cannot.
        val c = RoadComposer()
        val box = Box(0.15f, 0.44f, 0.32f, 0.72f)
        fun frame(f: Int, fresh: Boolean) = c.compose(
            listOf(Detection(box, VehicleKind.CAR, 0.8f, id = 5, fresh = fresh)), listOf(PlacedVehicle(5, VehicleKind.CAR, 8f, -3f, false)),
            emptyList(), band, LaneState(), 0.5f, 60f, 0.5625f, 0.75f, 0f, 0f, street, street, false, null, 0f, f * 100L
        ).things
        var last = emptyList<Thing>()
        for (f in 0..10) last = frame(f, fresh = f % 2 == 0)
        assertEquals(1, last.size)
        // Unseen for longer than a look's turn, it has gone out of the picture: let go, and drawn on no longer than any
        // vehicle missed for a moment is (LaneHold.COAST_MS).
        for (f in 11..15) frame(f, false)
        assertTrue(frame(16, false).isEmpty())
    }
}
