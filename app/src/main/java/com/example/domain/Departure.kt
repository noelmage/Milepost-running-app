package com.example.domain

enum class DepartureAction { UNKNOWN, STAY, PLAN, WAIT, GO, TIGHT, SKIP }

data class Departure(val action: DepartureAction, val spare: Int? = null, val leave: Long? = null)

// A null clock means planning. A null transfer means we don't know the origin.
fun departure(eta: Long, travel: Int?, buffer: Int, now: Long?): Departure {
    if (travel == null) return Departure(DepartureAction.UNKNOWN)
    if (travel == 0) return Departure(DepartureAction.STAY)
    val arriveBy = eta - travel * 60_000L
    val leave = arriveBy - buffer * 60_000L
    if (now == null) return Departure(DepartureAction.PLAN, leave = leave)
    val spare = (leave - now).floorDiv(60_000L).toInt()
    val action = when {
        now > arriveBy -> DepartureAction.SKIP
        now > leave -> DepartureAction.TIGHT
        spare <= 5 -> DepartureAction.GO
        else -> DepartureAction.WAIT
    }
    return Departure(action, spare, leave)
}
