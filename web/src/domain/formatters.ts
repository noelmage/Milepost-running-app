import {
  BREAK_CATEGORIES,
  CheerPlan,
  ComputedSpotSchedule,
  FEASIBILITY_LABELS,
  KM_PER_MILE,
} from './models';

export function formatClockTime(epochMillis: number): string {
  return new Date(epochMillis).toLocaleTimeString([], {
    hour: 'numeric',
    minute: '2-digit',
  });
}

export function formatRaceDate(epochMillis: number): string {
  return new Date(epochMillis).toLocaleDateString([], {
    month: 'short',
    day: 'numeric',
    year: 'numeric',
  });
}

export function formatDateTime(epochMillis: number): string {
  const datePart = new Date(epochMillis).toLocaleDateString([], {
    weekday: 'short',
    month: 'short',
    day: 'numeric',
  });
  return `${datePart} · ${formatClockTime(epochMillis)}`;
}

export function formatDurationHms(totalSeconds: number): string {
  const safe = Math.max(0, Math.trunc(totalSeconds));
  const h = Math.floor(safe / 3600);
  const m = Math.floor((safe % 3600) / 60);
  const s = safe % 60;
  return `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

export function formatPace(secPerKm: number, useMiles: boolean): string {
  const unitSec = useMiles ? Math.round(secPerKm * KM_PER_MILE) : secPerKm;
  const mins = Math.floor(unitSec / 60);
  const secs = unitSec % 60;
  const unit = useMiles ? '/mi' : '/km';
  return `${mins}:${String(secs).padStart(2, '0')}${unit}`;
}

export function formatPaceDelta(deltaSecPerKm: number, useMiles: boolean): string {
  const unitDelta = useMiles ? Math.round(deltaSecPerKm * KM_PER_MILE) : deltaSecPerKm;
  if (Math.abs(unitDelta) < 2) return 'On Goal Pace';
  const sign = unitDelta > 0 ? '+' : '-';
  const absSec = Math.abs(unitDelta);
  const unit = useMiles ? '/mi' : '/km';
  if (absSec >= 60) {
    return `${sign}${Math.floor(absSec / 60)}:${String(absSec % 60).padStart(2, '0')}${unit}`;
  }
  return `${sign}${absSec}s${unit}`;
}

export function formatDistance(km: number, useMiles: boolean): string {
  if (useMiles) {
    return `Mi ${(km / KM_PER_MILE).toFixed(1)}`;
  }
  return `${km.toFixed(1)} km`;
}

export function formatDistanceValue(km: number, useMiles: boolean): string {
  if (useMiles) {
    return `${(km / KM_PER_MILE).toFixed(1)} mi`;
  }
  return `${km.toFixed(1)} km`;
}

export function buildMapsNavigationUrl(
  lat: number,
  lng: number,
  spotName: string,
  mode: 'transit' | 'driving' | 'walking' | 'bicycling' = 'transit',
  address?: string,
): string {
  const ua = typeof navigator !== 'undefined' ? navigator.userAgent : '';
  const isApple = /iPhone|iPad|iPod|Macintosh/i.test(ua);
  const cleanAddress = (address ?? '').trim();
  const hasFullAddress = cleanAddress.includes(',');
  const encodedName = encodeURIComponent(spotName);
  if (isApple) {
    const dirflg = mode === 'driving' ? 'd' : mode === 'walking' ? 'w' : mode === 'bicycling' ? 'b' : 'r';
    if (hasFullAddress) {
      return `https://maps.apple.com/?daddr=${encodeURIComponent(cleanAddress)}&ll=${lat},${lng}&dirflg=${dirflg}`;
    }
    return `https://maps.apple.com/?daddr=${lat},${lng}&q=${encodedName}&dirflg=${dirflg}`;
  }
  const dest = hasFullAddress ? encodeURIComponent(cleanAddress) : `${lat},${lng}`;
  return `https://www.google.com/maps/dir/?api=1&destination=${dest}&travelmode=${mode}`;
}

export function buildShareableItineraryText(
  plan: CheerPlan,
  schedule: ComputedSpotSchedule[],
  originUrl?: string,
): string {
  const lines: string[] = [];
  lines.push(`MILEPOST CHEER PLAN — ${plan.raceName}`);
  const bibPart = plan.runnerBib.trim() ? ` (Bib #${plan.runnerBib.trim()})` : '';
  lines.push(`Runner: ${plan.runnerName}${bibPart}`);
  lines.push(
    `Wave: ${formatDateTime(plan.waveStartEpochMillis)} | Target Pace: ${formatPace(plan.targetPaceSecPerKm, plan.useMiles)}`,
  );
  lines.push(`Crew Join Code: ${plan.shareCode}`);
  if (originUrl) {
    lines.push(`Join Link: ${originUrl}/?code=${encodeURIComponent(plan.shareCode)}`);
  }
  lines.push('');
  lines.push('Race-Day Itinerary:');
  schedule.forEach((item, idx) => {
    const skippedTag = item.isSkippedByMe ? ' [Skipped by me]' : '';
    if (item.isParkingStop) {
      const parkByText = item.parkByEpochMillis
        ? `Park by ${formatClockTime(item.parkByEpochMillis)}`
        : 'Parking Stop';
      const walkPart =
        item.parkingWalkMinutes !== null
          ? ` · ${item.parkingWalkMinutes}m walk${item.nextAttendedCheerSpotName ? ` to ${item.nextAttendedCheerSpotName}` : ''}`
          : '';
      lines.push(`${idx + 1}. [Parking] ${item.spot.name} — ${parkByText}${walkPart}${skippedTag}`);
      if ((item.spot.address ?? '').trim()) {
        lines.push(`   Address: ${(item.spot.address ?? '').trim()}`);
      }
      if (
        !item.isSkippedByMe &&
        item.previousAttendedSpotName !== null &&
        item.recommendedLeavePrevEpochMillis !== null
      ) {
        lines.push(
          `   Leave ${item.previousAttendedSpotName} by ${formatClockTime(item.recommendedLeavePrevEpochMillis)} (${FEASIBILITY_LABELS[item.feasibility]})`,
        );
      }
      if (item.spot.crowdNote.trim()) {
        lines.push(`   Note: ${item.spot.crowdNote.trim()}`);
      }
      return;
    }

    if (item.isBreakStop) {
      const catLabel = item.spot.breakCategory
        ? BREAK_CATEGORIES[item.spot.breakCategory].shortLabel
        : 'Break';
      const arriveEpoch = item.breakArriveEpochMillis ?? item.runnerEtaEpochMillis;
      lines.push(
        `${idx + 1}. [${catLabel}] ${item.spot.name} — Meet ${formatClockTime(arriveEpoch)} (${item.spot.plannedStayMinutes || 25}m)${skippedTag}`,
      );
      if (item.recommendedLeavePrevEpochMillis !== null && item.nextAttendedCheerSpotName) {
        lines.push(
          `   Leave by ${formatClockTime(item.recommendedLeavePrevEpochMillis)} for ${item.nextAttendedCheerSpotName}`,
        );
      }
      if (item.spot.crowdNote.trim()) {
        lines.push(`   Note: ${item.spot.crowdNote.trim()}`);
      }
      return;
    }

    lines.push(
      `${idx + 1}. ${item.spot.name} (${formatDistance(item.spot.distanceKm, plan.useMiles)}) — ETA ${formatClockTime(item.runnerEtaEpochMillis)}${skippedTag}`,
    );
    if ((item.spot.address ?? '').trim()) {
      lines.push(`   Address: ${(item.spot.address ?? '').trim()}`);
    }
    if (!item.isSkippedByMe && item.recommendedLeavePrevEpochMillis !== null) {
      const verb = item.inboundFromParking
        ? 'Walk from parking by'
        : item.previousAttendedSpotName === null
          ? 'Arrive by'
          : 'Leave by';
      const transferPart =
        item.previousAttendedSpotName !== null && item.estimatedTransferMinutes > 0
          ? ` (${item.baseTransitMinutes}m move + ${item.congestionDelayMinutes}m crowd · ${FEASIBILITY_LABELS[item.feasibility]})`
          : '';
      lines.push(`   ${verb} ${formatClockTime(item.recommendedLeavePrevEpochMillis)}${transferPart}`);
    }
    if (item.spot.crowdNote.trim()) {
      lines.push(`   Spot: ${item.spot.crowdNote.trim()}`);
    }
    if (item.spot.transitTip.trim()) {
      lines.push(`   Transit: ${item.spot.transitTip.trim()}`);
    }
  });
  lines.push('');
  lines.push(
    `Open Milepost and enter code ${plan.shareCode} to track live splits and coordinate spots together!`,
  );
  return lines.join('\n');
}
