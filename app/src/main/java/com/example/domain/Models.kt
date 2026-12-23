package com.example.domain

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

const val KM_PER_MILE = 1.609344

enum class CourseSource {
    PRESET,
    GPX;

    companion object {
        fun fromWire(raw: String?): CourseSource =
            entries.firstOrNull { it.name == raw } ?: PRESET
    }
}

enum class TravelMode(
    val label: String,
    val shortLabel: String,
    val speedKmPerHour: Double,
    val baseOverheadMinutes: Int
) {
    WALK("Walking Only", "Walk", 4.5, 3),
    TRANSIT_WALK("Transit + Walk", "Transit", 16.5, 9),
    BIKE_WALK("Bike / Scooter", "Bike", 13.5, 4);

    companion object {
        fun fromWire(raw: String?): TravelMode =
            entries.firstOrNull { it.name == raw } ?: TRANSIT_WALK
    }
}

enum class TrafficLevel(
    val label: String,
    val subtitle: String,
    val travelMultiplier: Double,
    val crossingPenaltyMinutes: Int
) {
    LIGHT("Light", "Open sidewalks, fast transfers", 1.0, 2),
    MODERATE("Moderate", "Typical city race crowds", 1.25, 6),
    HEAVY("Heavy", "Packed trains & road closures", 1.55, 12),
    MAJOR_CRUSH("Major Crush", "World Major barricade bottlenecks", 1.95, 18);

    companion object {
        fun fromWire(raw: String?): TrafficLevel =
            entries.firstOrNull { it.name == raw } ?: MODERATE
    }
}

enum class RaceStatus(val label: String) {
    PLANNED("Planned"),
    LIVE("Race Live"),
    FINISHED("Finished");

    companion object {
        fun fromWire(raw: String?): RaceStatus =
            entries.firstOrNull { it.name == raw } ?: PLANNED
    }
}

enum class CrewRole(val label: String) {
    ORGANIZER("Organizer"),
    SUPPORTER("Supporter");

    companion object {
        fun fromWire(raw: String?): CrewRole =
            entries.firstOrNull { it.name == raw } ?: SUPPORTER
    }
}

enum class CrewStatus(val label: String) {
    PLANNING("Planning"),
    EN_ROUTE("En Route"),
    AT_SPOT("At Spot"),
    CHEERING("Cheering!"),
    DONE("Heading to Finish");

    companion object {
        fun fromWire(raw: String?): CrewStatus =
            entries.firstOrNull { it.name == raw } ?: PLANNING
    }
}

enum class FeasibilityRating(val label: String) {
    COMFORTABLE("Comfortable"),
    TIGHT("Tight Margin"),
    AT_RISK("At Risk")
}

enum class SpotType {
    CHEER,
    BREAK,
    PARKING;

    companion object {
        fun fromWire(raw: String?): SpotType =
            entries.firstOrNull { it.name == raw } ?: CHEER
    }
}

enum class BreakCategory(val label: String, val shortLabel: String) {
    COFFEE("Coffee & Cafe", "Coffee"),
    FOOD("Lunch & Food", "Food"),
    REGROUP("Regroup & Hangout", "Regroup"),
    REST("Rest & Shade", "Rest");

    companion object {
        fun fromWire(raw: String?): BreakCategory? =
            entries.firstOrNull { it.name == raw }
    }
}

enum class SpotDifficulty(val label: String, val shortLabel: String, val subtitle: String) {
    EASY("Easy to Reach", "Easy", "Comfortable buffer before runner ETA"),
    TIGHT("Tight Squeeze", "Tight", "Move right after your previous cheer"),
    STRETCH("Stretch / Squad Split", "Squad Split", "Ideal if a teammate covers the prior stop")
}

data class RoutePoint(
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val km: Double = 0.0
) {
    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "lat" to lat,
        "lng" to lng,
        "km" to km
    )

    companion object {
        fun fromMap(map: Map<*, *>): RoutePoint? {
            val lat = (map["lat"] as? Number)?.toDouble() ?: return null
            val lng = (map["lng"] as? Number)?.toDouble() ?: return null
            val km = (map["km"] as? Number)?.toDouble() ?: 0.0
            return RoutePoint(lat = lat, lng = lng, km = km)
        }
    }
}

data class CandidateSpot(
    val name: String,
    val distanceKm: Double,
    val latitude: Double,
    val longitude: Double,
    val crowdNote: String,
    val transitTip: String,
    val priorityScore: Double = 1.0,
    val address: String = ""
)

data class PresetCourse(
    val id: String,
    val name: String,
    val city: String,
    val editionNote: String,
    val totalDistanceKm: Double,
    val routePoints: List<RoutePoint>,
    val candidateSpots: List<CandidateSpot>
)

@Keep
@IgnoreExtraProperties
data class CheerPlan(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val memberUids: List<String> = emptyList(),
    val shareCode: String = "",
    val raceName: String = "",
    val courseSource: String = CourseSource.PRESET.name,
    val presetCourseId: String = "",
    val totalDistanceKm: Double = 42.195,
    val runnerName: String = "",
    val runnerBib: String = "",
    val waveStartEpochMillis: Long = 0L,
    val startTimeSetBySplit: Boolean = false,
    val startTimeCorrected: Boolean = false,
    val targetPaceSecPerKm: Int = 310,
    val travelMode: String = TravelMode.TRANSIT_WALK.name,
    val trafficLevel: String = TrafficLevel.MODERATE.name,
    val arrivalBufferMinutes: Int = 15,
    val useMiles: Boolean = true,
    val raceStatus: String = RaceStatus.PLANNED.name,
    val routePoints: List<Map<String, Any>> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun parsedCourseSource(): CourseSource = CourseSource.fromWire(courseSource)
    fun parsedTravelMode(): TravelMode = TravelMode.fromWire(travelMode)
    fun parsedTrafficLevel(): TrafficLevel = TrafficLevel.fromWire(trafficLevel)
    fun parsedRaceStatus(): RaceStatus = RaceStatus.fromWire(raceStatus)

    fun resolvedRoutePoints(): List<RoutePoint> {
        if (parsedCourseSource() == CourseSource.PRESET && presetCourseId.isNotBlank()) {
            PresetMarathonCourses.findById(presetCourseId)?.routePoints?.let { presetPoints ->
                if (presetPoints.size >= 2) return presetPoints
            }
        }
        val fromDoc = routePoints.mapNotNull { RoutePoint.fromMap(it) }
        if (fromDoc.size >= 2) return fromDoc
        return PresetMarathonCourses.findById(presetCourseId)?.routePoints
            ?: PresetMarathonCourses.all.first().routePoints
    }

    fun resolveSpotAddress(spot: ViewingSpot): String {
        val preset = presetCourseId.takeIf { it.isNotBlank() }?.let { PresetMarathonCourses.findById(it) }
        val explicit = spot.address.trim()
        if (explicit.isNotEmpty()) {
            if (!explicit.contains(",") && preset != null && preset.city.isNotBlank()) {
                return "$explicit, ${preset.city}"
            }
            return explicit
        }
        if (preset == null) return ""
        val trimmedName = spot.name.trim()
        val byName = preset.candidateSpots.firstOrNull { candidate ->
            candidate.address.isNotBlank() && candidate.name.equals(trimmedName, ignoreCase = true)
        }
        if (byName != null) return byName.address
        val byProximity = preset.candidateSpots
            .filter { it.address.isNotBlank() }
            .minByOrNull { candidate ->
                ViewingSpotOptimizer.haversineKm(
                    candidate.latitude, candidate.longitude,
                    spot.latitude, spot.longitude
                )
            }
        if (byProximity != null &&
            ViewingSpotOptimizer.haversineKm(
                byProximity.latitude, byProximity.longitude,
                spot.latitude, spot.longitude
            ) < 0.15
        ) {
            return byProximity.address
        }
        return ""
    }
}

const val MAX_ITINERARY_STOPS = 51

@Keep
@IgnoreExtraProperties
data class ViewingSpot(
    @DocumentId val id: String = "",
    val orderIndex: Int = 0,
    val name: String = "",
    val distanceKm: Double = 0.0,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val crowdNote: String = "",
    val transitTip: String = "",
    val locked: Boolean = false,
    val transitMinutes: Int = 0,
    val congestionMinutes: Int = 0,
    val spotType: String = SpotType.CHEER.name,
    val address: String = "",
    val breakCategory: String = "",
    val plannedStayMinutes: Int = 0,
    val plannedStartEpochMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun parsedSpotType(): SpotType = SpotType.fromWire(spotType)
    fun parsedBreakCategory(): BreakCategory? = BreakCategory.fromWire(breakCategory)
    fun isCheerStop(): Boolean = parsedSpotType() == SpotType.CHEER
    fun isBreakStop(): Boolean = parsedSpotType() == SpotType.BREAK
    fun isParkingStop(): Boolean = parsedSpotType() == SpotType.PARKING
    fun hasExplicitBreakTime(): Boolean = isBreakStop() && plannedStartEpochMillis > 0L
}

@Keep
@IgnoreExtraProperties
data class SplitCheckIn(
    @DocumentId val id: String = "",
    val distanceKm: Double = 0.0,
    val elapsedSeconds: Int = 0,
    val observedAtEpochMillis: Long = 0L,
    val recordedByUid: String = "",
    val verifiedAuthorName: String = "",
    val note: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun observationEpochMillis(): Long = observedAtEpochMillis.takeIf { it > 0 }
        ?: createdAt?.toDate()?.time ?: 0L
}

@Keep
@IgnoreExtraProperties
data class CrewMember(
    @DocumentId val id: String = "",
    val displayName: String = "",
    val role: String = CrewRole.SUPPORTER.name,
    val assignedSpotId: String = "",
    val status: String = CrewStatus.PLANNING.name,
    val statusNote: String = "",
    val skippedSpotIds: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun parsedRole(): CrewRole = CrewRole.fromWire(role)
    fun parsedStatus(): CrewStatus = CrewStatus.fromWire(status)
    fun isCheckedInAt(spotId: String): Boolean = assignedSpotId == spotId && status == CrewStatus.AT_SPOT.name
    fun isSkipping(spotId: String): Boolean = spotId.isNotBlank() && skippedSpotIds.contains(spotId)
}

data class CrewSpotCoverage(
    val attendingMembers: List<CrewMember> = emptyList(),
    val checkedInMembers: List<CrewMember> = emptyList(),
    val skippingMembers: List<CrewMember> = emptyList()
) {
    val isUncovered: Boolean get() = attendingMembers.isEmpty() && skippingMembers.isNotEmpty()
}

data class ComputedSpotSchedule(
    val spot: ViewingSpot,
    val runnerEtaEpochMillis: Long,
    val runnerElapsedSeconds: Int,
    val recommendedLeavePrevEpochMillis: Long?,
    val estimatedTransferMinutes: Int,
    val baseTransitMinutes: Int,
    val congestionDelayMinutes: Int,
    val marginMinutes: Int,
    val feasibility: FeasibilityRating,
    val passedByRunner: Boolean,
    val distanceFromPrevKm: Double?,
    val isSkippedByMe: Boolean = false,
    val isBreakStop: Boolean = false,
    val isParkingStop: Boolean = false,
    val parkByEpochMillis: Long? = null,
    val parkingWalkMinutes: Int? = null,
    val parkingWalkDistanceKm: Double? = null,
    val inboundFromParking: Boolean = false,
    val breakArriveEpochMillis: Long? = null,
    val breakAvailableMinutes: Int? = null,
    val breakExceedsWindow: Boolean = false,
    val previousAttendedSpotName: String? = null,
    val nextAttendedCheerSpotName: String? = null,
    val crewCoverage: CrewSpotCoverage = CrewSpotCoverage()
)

data class SuggestedSpotOption(
    val candidate: CandidateSpot,
    val difficulty: SpotDifficulty,
    val runnerEtaEpochMillis: Long,
    val estimatedTransferMinutes: Int,
    val limitingMarginMinutes: Int,
    val reasonText: String,
    val alreadyInPlan: Boolean
)

data class LiveRaceTelemetry(
    val effectiveElapsedSeconds: Int,
    val estimatedDistanceKm: Double,
    val projectedPaceSecPerKm: Int,
    val paceDeltaSecPerKm: Int,
    val projectedFinishSeconds: Int,
    val runnerPosition: RoutePoint,
    val latestSplit: SplitCheckIn?,
    val nextSpot: ComputedSpotSchedule?,
    val minutesUntilNextSpot: Int?,
    val previewModeActive: Boolean
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
