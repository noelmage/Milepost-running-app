# Milepost on race day

A spectator deciding whether to leave a crowded corner should see the last sighting, the margin for getting to the next stop and who else is covering it. Give those facts the first screen. Keep the route, split history and plan editor within reach for people who need the details.

This is a review of the current implementation and synthetic race scenarios. The proposed field tests below are still needed. No live crews were observed.

## Where is my runner likely to be?

| Feature | Decision | What belongs on race day |
| --- | --- | --- |
| Just Passed, manual splits and offline saves | Keep prominent | Show the distance, observation time and delivery state together. A local save can move this phone’s ETA before anyone else sees it. Distinguish waiting, server confirmation and rejection. Server confirmation cannot prove that another person read it. |
| Pace projection, map marker and estimated finish | Simplify | Lead with “Seen at 10 km at 9:50, 10 minutes ago.” Then give an estimated position and next arrival. A moving dot can look like GPS tracking. Label the estimate and say when it relies entirely on target pace. Put the pace delta behind details. |
| Wave start, start gun and inferred start | Keep the source visible | Show who can correct the clock. Corrections preserve the original split reports. A wrong elapsed split still needs review in the log. Test whether a group can recover from a mistaken first sighting. |
| Finish and reopen | Keep separate from timing | Ending coordination alone supplies no finish time. A finish-line sighting is crew evidence, never an official chip result. Explain conflicting finish reports and make the log easy to find. Check for pending sightings before closing a race. |

**Field test.** Give a spectator a stale sighting, a late manual entry and a disconnected phone. Ask what was actually seen, when, what the crew can see and how certain the estimate is. Count misidentified observations and time to answer. Compare projected arrivals with the next observed passage before choosing a confidence range.

## Can I reach the next viewing spot in time?

| Feature | Decision | What belongs on race day |
| --- | --- | --- |
| Itinerary, arrival buffer, transfer time and feasibility | Redesign first | Put the leave-by time and minutes to spare beside the runner ETA. Name the assumed departure stop. Offer Stay, Directions and Skip for me. If the starting point is unknown, ask for it before promising a transfer. |
| Suggestions, skip and reorder | Keep personal skip prominent | Show the next reachable alternative and the effect of skipping. Separate a personal skip from changing the order for the entire group. Keep bulk edits and locked stops in planning. |
| Map, preset courses, imported routes, pin repair and address search | Keep the map, move setup to planning | Open on the relevant two stops. Show the planned crossing and a directions link. Treat distance, traffic allowances and mode speeds as estimates. A route across a closed bridge can be impossible despite a positive time margin. |
| Parking, breaks and nearby places | Show when relevant | Count the walk from parking and time spent at a break. Surface a break only if the crew has enough spare time. Keep place search in details and show what is unavailable offline. |
| Dry-Run and Android readiness alerts | Keep optional | Rehearsal is useful before race day. Make the transition back to live unmistakable. An alert should name a stop and deadline, expire after a skip or finish, and never be scheduled from the rehearsal clock. |

**Field test.** Walk the same transfer on an open street, at a controlled crossing and near a closure. Record predicted and actual arrival, the buffer, missed runners and needless waiting. Prioritize cases marked reachable where a spectator arrived late. Calibrate by mode before introducing tighter promises.

## What is the rest of my crew doing?

| Feature | Decision | What belongs on race day |
| --- | --- | --- |
| Check-ins, attendance, skips and notes | Elevate coverage at the next two stops | Name who checked in, who plans to attend and who is skipping. Show when each check-in was made and when this device last synced. Treat silence as unknown. |
| Shared split log and status editor | Simplify | Show the latest relevant update inline. Keep the full history, correction and retry controls in the log. Preserve a draft while someone else checks in. Avoid a second generic status prompt after a spot check-in. |
| Join codes, sharing, code rotation, member removal and plan deletion | Keep in crew management | Keep a short join path and explain who can change a shared plan. Move administrative and destructive actions away from one-tap sightings. A shared itinerary snapshot needs a timestamp. |
| Plan hub, setup, target calculators and history | Keep outside the live view | Resume the current plan directly. Explain the 12-hour split limit before accepting a longer target. Show when a plan expires so crews can save their records. |

**Field test.** Have two supporters cover different stops while one phone loses connectivity. Ask each who is physically present and which sighting has been shared. Test an accidental finish while a split is waiting. Observe whether a designated backup needs clock controls before changing member permissions.

## Order of work after this release

1. Prototype one compact next-stop card with a leave-by time, a named starting point, a fallback stop and the latest confirmed sighting. Test whether people can decide to stay, move or skip in ten seconds.
2. Add sighting age, estimate source and crew coverage to that card. Test whether people distinguish a device-only update from a confirmed one and a planned attendee from someone on site.
3. Validate transfers on actual courses, then tune recommendations and alerts. Remove duplicate live controls only after the prototype still supports the three decisions with one hand and poor connectivity.

For each prototype, ask three additional questions. Am I rehearsing or changing the shared plan? Has the crew received my sighting? Which times were observed and which were estimated?

## Implementation references

- [Web race screen](../web/src/components/RaceDayScreen.tsx) and [Android race screen](../app/src/main/java/com/example/ui/screens/RaceDayCommandScreen.kt)
- [Transfer and pace calculations](../web/src/domain/paceEngine.ts), [offline queue](../web/src/data/pendingSplitQueue.ts) and [finish cases](../shared/finished-race.csv)
- [Shared operations and limits](../functions/milepost.js), [access rules](../firestore.rules) and [plan retention](../functions/planDeletion.js)
