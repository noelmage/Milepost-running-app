import { BOSTON_COURSE as course } from '../src/domain/presetCourses';

export const plan = {
  id: 'p', ownerId: 'u', memberUids: ['u'], shareCode: 'ABC123',
  raceName: 'Boston Marathon', courseSource: 'PRESET', presetCourseId: course.id,
  totalDistanceKm: 42.195, runnerName: 'Jordan', runnerBib: '101',
  waveStartEpochMillis: Date.now() - 3_600_000, targetPaceSecPerKm: 320,
  travelMode: 'WALK', trafficLevel: 'MODERATE', arrivalBufferMinutes: 5,
  useMiles: true, raceStatus: 'LIVE', routePoints: [], createdAtMillis: 1, updatedAtMillis: 1,
};

export const spots = course.candidateSpots.slice(0, 4).map((spot, index) => ({
  ...spot, id: 's' + index, orderIndex: index, spotType: 'CHEER', locked: false,
  transitMinutes: 0, congestionMinutes: 0, breakCategory: null,
  plannedStayMinutes: 0, plannedStartEpochMillis: 0,
}));

export const member = {
  id: 'u', displayName: 'Morgan', role: 'ORGANIZER', assignedSpotId: '',
  status: 'PLANNING', statusNote: '', skippedSpotIds: [],
};
