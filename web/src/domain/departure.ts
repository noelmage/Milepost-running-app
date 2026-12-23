// The itinerary margin compares two scheduled arrivals. This window answers
// a different question: what if I left the specified origin right now?
export function departure(eta: number, travel: number | null, buffer: number, now: number | null) {
  if (travel === null || travel === 0) {
    return { action: travel === null ? 'UNKNOWN' : 'STAY', spare: null, leave: null } as const;
  }
  const arriveBy = eta - travel * 60000;
  const leave = arriveBy - buffer * 60000;
  if (now === null) return { action: 'PLAN', spare: null, leave } as const;
  const spare = Math.floor((leave - now) / 60000);
  const action = now > arriveBy ? 'SKIP' : now > leave ? 'TIGHT' : spare <= 5 ? 'GO' : 'WAIT';
  return { action, spare, leave } as const;
}
