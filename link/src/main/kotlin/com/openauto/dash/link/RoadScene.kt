package com.openauto.dash.link

import com.openauto.dash.roadwatch.RoadPicture
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Phone → head unit, about ten times a second while Road watch runs on the
 * phone: what its camera sees of the road ahead (RoadWatch in the companion).
 * The head unit, which knows the car's own speed and its indicators, decides
 * from it what to warn about (RoadRules). It stops coming when Road watch is
 * closed; a car too old to know it skips it.
 */
@Serializable
@SerialName("road")
data class RoadScene(
    /**
     * Where the car is in its lane: 0 its usual place, about ±0.25 a wheel on
     * the line, positive to the right. Null while the lane isn't seen.
     */
    val offset: Float? = null,
    /** The lane's lines seen, 0 to 2. */
    val lines: Int = 0,
    /** About how far the vehicle ahead in the lane is, metres; null for none. */
    val leadM: Float? = null,
    /** How fast it comes nearer, m/s (negative: it pulls away); null while not yet known. */
    val closingMps: Float? = null,
    /** Seconds until the car reaches it at this rate; null when not closing. */
    val ttcS: Float? = null,
    /** What it is: "car", "truck", "bus", "motorcycle", "bicycle". */
    val leadKind: String? = null,
    /** The phone's GPS speed, for a car that doesn't give its own. */
    val speedKmh: Float? = null,
    /** The phone has the model that finds vehicles: without it, only the lane is watched. */
    val vehicles: Boolean = true,
    /**
     * A speed limit just read off a sign, km/h: sent for a couple of seconds
     * after it is read, null otherwise. The car holds it for the road ahead.
     */
    val signKmh: Int? = null,
    /**
     * The sign that ends a limit (the number struck through, or the bars of
     * "end of all restrictions") was just passed: true for a couple of
     * seconds after it is seen. The car drops the sign's limit and goes back
     * to the map's. A car too old to know it keeps the limit, as before.
     */
    val signEnd: Boolean = false,
    /**
     * A traffic light ahead shows green and no more than one vehicle stands before the car ([RoadPicture.greenAhead]):
     * a car that stays put on it is told so (RoadWarning.GREEN_LIGHT). A car too old to know it says nothing.
     */
    val greenAhead: Boolean = false,
    /**
     * A round red sign other than a limit just read (no overtaking, no entry...: a
     * [com.openauto.dash.roadwatch.RoadSign.label]), sent for a couple of seconds after it is
     * read, null otherwise. A car too old to know it, or a label it doesn't know, skips it.
     */
    val sign: String? = null
) : LinkMessage

/**
 * Head unit → phone, a few times a second while Road watch runs on the
 * phone: what the car says of itself, for the phone to write into its
 * recording of the road (RoadRecorder) and keep beside a clip. Only what the
 * car gives; a field the car doesn't say stays null. A phone too old to know
 * it skips it.
 */
@Serializable
@SerialName("car_telemetry")
data class CarTelemetry(
    /** The car's own speed (the OBD adapter, the CAN box), not the phone's GPS. */
    val speedKmh: Int? = null,
    val rpm: Int? = null,
    val turnLeft: Boolean = false,
    val turnRight: Boolean = false,
    val hazard: Boolean = false,
    /** The headlights (dipped or main beam) are on. */
    val lights: Boolean = false,
    /** Experimental features are switched on in the car's Settings: the phone may offer its drawn road. */
    val experimental: Boolean = false
) : LinkMessage

/**
 * Head unit → phone: keep a clip of the road around now (the hazard lights
 * went on, a button was pressed). [reason] names why, for the clip's notes:
 * "hazard", "button".
 */
@Serializable
@SerialName("keep_clip")
data class KeepClip(val reason: String) : LinkMessage

/**
 * Phone → head unit, a few times a second while Road watch runs and the
 * car's Experimental features are on: the road ahead as a drawing (issue
 * 179), for the head unit's Drawn road tile to paint with RoadPainter as the
 * phone's 3D road does. A car too old to know it skips it.
 */
@Serializable
@SerialName("road_sketch")
data class RoadSketch(val picture: RoadPicture) : LinkMessage

/**
 * Phone → head unit: a wall Road watch's camera saw, laid flat ([com.openauto.dash.roadwatch.WallPhoto.texture]), for
 * the World in 3D to wear. Sent once for each wall, and again only when the camera saw it a fifth wider. [lat], [lon]:
 * its middle; [facing]: the way it faces, degrees from north; [seen]: how many pixels wide the camera saw it; [jpeg] in
 * base64, or empty with [like]: the id of a wall sent before whose photo is nine tenths the same, to wear instead. Answered with a [WallTextureAck]: until then the phone keeps it to send again.
 */
@Serializable
@SerialName("wall_texture")
data class WallTexture(
    val id: String, val lat: Double, val lon: Double, val facing: Float, val widthM: Float, val heightM: Float, val seen: Int, val jpeg: String, val like: String = ""
) : LinkMessage

/**
 * Head unit → phone, when they connect: the car holds the first [have] of the phone's street looks for its World in
 * 3D; the phone sends those after ([StreetLooksPart]). A phone too old to know it skips it.
 */
@Serializable
@SerialName("street_looks_want")
data class StreetLooksWant(val have: Int) : LinkMessage

/**
 * Phone → head unit: what streets driven look like, as Road watch had them described ([BuildingLook] about a spot),
 * for the World in 3D's houses. [from]: the place of the first of [spots] among all the phone holds; the car takes a
 * part that follows what it holds, starts again with one from 0, and leaves any other.
 */
@Serializable
@SerialName("street_looks")
data class StreetLooksPart(val from: Int, val spots: List<LookSpot>) : LinkMessage

@Serializable
data class LookSpot(val lat: Double, val lon: Double, val look: BuildingLook)

/** Head unit → phone, when they connect: as [StreetLooksWant], for the walls, fences, hedges and lamps Gemini saw ([StreetPropsPart]). */
@Serializable
@SerialName("street_props_want")
data class StreetPropsWant(val have: Int) : LinkMessage

/** Phone → head unit: as [StreetLooksPart], what Gemini saw standing along streets driven, where Road watch placed each. */
@Serializable
@SerialName("street_props")
data class StreetPropsPart(val from: Int, val props: List<PropSpot>) : LinkMessage

/** A [kind] (com.openauto.dash.roadwatch.Props' names) at ([lat], [lon]); a wall, fence or hedge runs [lenM] heading [turnDeg] from north, in [colour] (RGB, 0 not said). */
@Serializable
data class PropSpot(val kind: String, val lat: Double, val lon: Double, val turnDeg: Double = 0.0, val lenM: Double = 0.0, val colour: Int = 0)

/** Head unit → phone: the [WallTexture] [id] is kept (or was no better than the one held). */
@Serializable
@SerialName("wall_texture_ack")
data class WallTextureAck(val id: String) : LinkMessage

/**
 * Head unit → phone, when the phone starts watching the road: the driver's own
 * car from behind (its car pack's picture, a small PNG, base64), for the
 * phone's 3D road to show in place of its drawn car.
 */
@Serializable
@SerialName("own_car_back")
data class OwnCarBack(val png: String) : LinkMessage

/**
 * Head unit → phone, when the phone starts watching the road: the driver's
 * Mapbox token (Your API keys), for Road watch's 3D map to draw Mapbox's map.
 */
@Serializable
@SerialName("mapbox_token")
data class MapboxToken(val token: String) : LinkMessage
