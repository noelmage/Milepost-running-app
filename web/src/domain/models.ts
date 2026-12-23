export const KM_PER_MILE = 1.609344;
export const MARATHON_KM = 42.195;

export type CourseSource = 'PRESET' | 'GPX';
export type TravelMode = 'WALK' | 'TRANSIT_WALK' | 'BIKE_WALK';

export interface TravelModeConfig {
  id: TravelMode;
  label: string;
  shortLabel: string;
  speedKmPerHour: number;
  baseOverheadMinutes: number;
}

export const TRAVEL_MODES: Record<TravelMode, TravelModeConfig> = {
  WALK: {
    id: 'WALK',
    label: 'Walking Only',
    shortLabel: 'Walk',
    speedKmPerHour: 4.5,
    baseOverheadMinutes: 3,
  },
  TRANSIT_WALK: {
    id: 'TRANSIT_WALK',
    label: 'Transit + Walk',
    shortLabel: 'Transit',
    speedKmPerHour: 16.5,
    baseOverheadMinutes: 9,
  },
  BIKE_WALK: {
    id: 'BIKE_WALK',
    label: 'Bike / Scooter',
    shortLabel: 'Bike',
    speedKmPerHour: 13.5,
    baseOverheadMinutes: 4,
  },
};

export type TrafficLevel = 'LIGHT' | 'MODERATE' | 'HEAVY' | 'MAJOR_CRUSH';

export interface TrafficLevelConfig {
  id: TrafficLevel;
  label: string;
  subtitle: string;
  travelMultiplier: number;
  crossingPenaltyMinutes: number;
}

export const TRAFFIC_LEVELS: Record<TrafficLevel, TrafficLevelConfig> = {
  LIGHT: {
    id: 'LIGHT',
    label: 'Light',
    subtitle: 'Open sidewalks, fast transfers',
    travelMultiplier: 1.0,
    crossingPenaltyMinutes: 2,
  },
  MODERATE: {
    id: 'MODERATE',
    label: 'Moderate',
    subtitle: 'Typical city race crowds',
    travelMultiplier: 1.25,
    crossingPenaltyMinutes: 6,
  },
  HEAVY: {
    id: 'HEAVY',
    label: 'Heavy',
    subtitle: 'Packed trains & road closures',
    travelMultiplier: 1.55,
    crossingPenaltyMinutes: 12,
  },
  MAJOR_CRUSH: {
    id: 'MAJOR_CRUSH',
    label: 'Major Crush',
    subtitle: 'World Major barricade bottlenecks',
    travelMultiplier: 1.95,
    crossingPenaltyMinutes: 18,
  },
};

export type RaceStatus = 'PLANNED' | 'LIVE' | 'FINISHED';
export type CrewRole = 'ORGANIZER' | 'SUPPORTER';
export type CrewStatus = 'PLANNING' | 'EN_ROUTE' | 'AT_SPOT' | 'CHEERING' | 'DONE';
export type FeasibilityRating = 'COMFORTABLE' | 'TIGHT' | 'AT_RISK';
export type SpotType = 'CHEER' | 'BREAK' | 'PARKING';
export type BreakCategory = 'COFFEE' | 'FOOD' | 'REGROUP' | 'REST';
export type SpotDifficulty = 'EASY' | 'TIGHT' | 'STRETCH';

export interface BreakCategoryConfig {
  id: BreakCategory;
  label: string;
  shortLabel: string;
  defaultStayMinutes: number;
}

export const BREAK_CATEGORIES: Record<BreakCategory, BreakCategoryConfig> = {
  COFFEE: {
    id: 'COFFEE',
    label: 'Coffee & Cafe',
    shortLabel: 'Coffee',
    defaultStayMinutes: 25,
  },
  FOOD: {
    id: 'FOOD',
    label: 'Lunch & Bites',
    shortLabel: 'Food',
    defaultStayMinutes: 45,
  },
  REGROUP: {
    id: 'REGROUP',
    label: 'Regroup & Hang',
    shortLabel: 'Regroup',
    defaultStayMinutes: 20,
  },
  REST: {
    id: 'REST',
    label: 'Rest & Warmup',
    shortLabel: 'Rest',
    defaultStayMinutes: 20,
  },
};

export const BREAK_CATEGORY_LIST: BreakCategory[] = ['COFFEE', 'FOOD', 'REGROUP', 'REST'];

export const SPOT_DIFFICULTY_ORDER: Record<SpotDifficulty, number> = {
  EASY: 0,
  TIGHT: 1,
  STRETCH: 2,
};

export const SPOT_DIFFICULTY_LABELS: Record<SpotDifficulty, string> = {
  EASY: 'Easy',
  TIGHT: 'Tight',
  STRETCH: 'Stretch',
};

export const RACE_STATUS_LABELS: Record<RaceStatus, string> = {
  PLANNED: 'Planned',
  LIVE: 'Race Live',
  FINISHED: 'Finished',
};

export const CREW_STATUS_LABELS: Record<CrewStatus, string> = {
  PLANNING: 'Planning',
  EN_ROUTE: 'En Route',
  AT_SPOT: 'At Spot',
  CHEERING: 'Cheering!',
  DONE: 'Heading to Finish',
};

export const FEASIBILITY_LABELS: Record<FeasibilityRating, string> = {
  COMFORTABLE: 'Comfortable',
  TIGHT: 'Tight Margin',
  AT_RISK: 'At Risk',
};

export interface RoutePoint {
  lat: number;
  lng: number;
  km: number;
}

export interface CandidateSpot {
  name: string;
  distanceKm: number;
  latitude: number;
  longitude: number;
  crowdNote: string;
  transitTip: string;
  priorityScore: number;
  address?: string;
}

export interface PresetCourse {
  id: string;
  name: string;
  city: string;
  editionNote: string;
  totalDistanceKm: number;
  routePoints: RoutePoint[];
  candidateSpots: CandidateSpot[];
}

export interface CheerPlan {
  id: string;
  ownerId: string;
  memberUids: string[];
  shareCode: string;
  raceName: string;
  courseSource: CourseSource;
  presetCourseId: string;
  totalDistanceKm: number;
  runnerName: string;
  runnerBib: string;
  waveStartEpochMillis: number;
  startTimeSetBySplit: boolean;
  startTimeCorrected?: boolean;
  targetPaceSecPerKm: number;
  travelMode: TravelMode;
  trafficLevel: TrafficLevel;
  arrivalBufferMinutes: number;
  useMiles: boolean;
  raceStatus: RaceStatus;
  routePoints: RoutePoint[];
  createdAtMillis: number;
  updatedAtMillis: number;
}

export const MAX_ITINERARY_STOPS = 51;

export interface ViewingSpot {
  id: string;
  orderIndex: number;
  name: string;
  distanceKm: number;
  latitude: number;
  longitude: number;
  crowdNote: string;
  transitTip: string;
  locked: boolean;
  transitMinutes: number;
  congestionMinutes: number;
  spotType: SpotType;
  address?: string;
  breakCategory: BreakCategory | null;
  plannedStayMinutes: number;
  plannedStartEpochMillis: number;
  createdAtMillis: number;
  updatedAtMillis: number;
}

export interface SplitCheckIn {
  id: string;
  distanceKm: number;
  elapsedSeconds: number;
  observedAtEpochMillis: number;
  recordedByUid: string;
  verifiedAuthorName: string;
  note: string;
  createdAtMillis: number;
}

export interface CrewMember {
  id: string;
  displayName: string;
  role: CrewRole;
  assignedSpotId: string;
  status: CrewStatus;
  statusNote: string;
  skippedSpotIds: string[];
  createdAtMillis: number;
  updatedAtMillis: number;
}

export interface CrewSpotCoverage {
  attendingMembers: CrewMember[];
  checkedInMembers: CrewMember[];
  skippingMembers: CrewMember[];
}

export interface SuggestedSpotOption {
  candidate: CandidateSpot;
  difficulty: SpotDifficulty;
  runnerEtaEpochMillis: number;
  estimatedTransferMinutes: number;
  limitingMarginMinutes: number;
  reasonText: string;
  alreadyInPlan: boolean;
}

export interface TransferEstimate {
  groundDistanceKm: number;
  baseTransitMinutes: number;
  congestionDelayMinutes: number;
  totalMinutes: number;
}

export interface ComputedSpotSchedule {
  spot: ViewingSpot;
  runnerEtaEpochMillis: number;
  runnerElapsedSeconds: number;
  recommendedLeavePrevEpochMillis: number | null;
  estimatedTransferMinutes: number;
  baseTransitMinutes: number;
  congestionDelayMinutes: number;
  marginMinutes: number;
  feasibility: FeasibilityRating;
  passedByRunner: boolean;
  distanceFromPrevKm: number | null;
  isSkippedByMe: boolean;
  isBreakStop: boolean;
  isParkingStop: boolean;
  parkByEpochMillis: number | null;
  parkingWalkMinutes: number | null;
  parkingWalkDistanceKm: number | null;
  inboundFromParking: boolean;
  breakArriveEpochMillis: number | null;
  breakAvailableMinutes: number | null;
  breakExceedsWindow: boolean;
  previousAttendedSpotName: string | null;
  nextAttendedCheerSpotName: string | null;
  crewCoverage: CrewSpotCoverage;
}

export interface LiveRaceTelemetry {
  effectiveElapsedSeconds: number;
  estimatedDistanceKm: number;
  projectedPaceSecPerKm: number;
  paceDeltaSecPerKm: number;
  projectedFinishSeconds: number;
  runnerPosition: RoutePoint;
  latestSplit: SplitCheckIn | null;
  nextSpot: ComputedSpotSchedule | null;
  minutesUntilNextSpot: number | null;
  previewModeActive: boolean;
}

export function parseCourseSource(raw: unknown): CourseSource {
  return raw === 'GPX' ? 'GPX' : 'PRESET';
}

export function parseTravelMode(raw: unknown): TravelMode {
  if (raw === 'WALK' || raw === 'TRANSIT_WALK' || raw === 'BIKE_WALK') return raw;
  return 'TRANSIT_WALK';
}

export function parseTrafficLevel(raw: unknown): TrafficLevel {
  if (raw === 'LIGHT' || raw === 'MODERATE' || raw === 'HEAVY' || raw === 'MAJOR_CRUSH') return raw;
  return 'MODERATE';
}

export function parseRaceStatus(raw: unknown): RaceStatus {
  if (raw === 'PLANNED' || raw === 'LIVE' || raw === 'FINISHED') return raw;
  return 'PLANNED';
}

export function parseCrewRole(raw: unknown): CrewRole {
  return raw === 'ORGANIZER' ? 'ORGANIZER' : 'SUPPORTER';
}

export function parseCrewStatus(raw: unknown): CrewStatus {
  if (
    raw === 'PLANNING' ||
    raw === 'EN_ROUTE' ||
    raw === 'AT_SPOT' ||
    raw === 'CHEERING' ||
    raw === 'DONE'
  ) {
    return raw;
  }
  return 'PLANNING';
}

export function parseSpotType(raw: unknown): SpotType {
  if (raw === 'BREAK' || raw === 'PARKING') return raw;
  return 'CHEER';
}

export function parseBreakCategory(raw: unknown): BreakCategory | null {
  if (raw === 'COFFEE' || raw === 'FOOD' || raw === 'REGROUP' || raw === 'REST') return raw;
  return null;
}

export function isCheerStop(spot: Pick<ViewingSpot, 'spotType'>): boolean {
  return spot.spotType === 'CHEER';
}

export function isBreakStop(spot: Pick<ViewingSpot, 'spotType'>): boolean {
  return spot.spotType === 'BREAK';
}

export function isParkingStop(spot: Pick<ViewingSpot, 'spotType'>): boolean {
  return spot.spotType === 'PARKING';
}

export function observationEpochMillis(split: SplitCheckIn): number {
  return split.observedAtEpochMillis > 0 ? split.observedAtEpochMillis : split.createdAtMillis;
}

export function isCrewCheckedInAt(member: CrewMember, spotId: string): boolean {
  return member.assignedSpotId === spotId && member.status === 'AT_SPOT';
}

export function isCrewSkipping(member: CrewMember, spotId: string): boolean {
  return spotId.length > 0 && member.skippedSpotIds.includes(spotId);
}

export function isSpotUncovered(coverage: CrewSpotCoverage): boolean {
  return coverage.attendingMembers.length === 0 && coverage.skippingMembers.length > 0;
}

export function emptyCrewCoverage(): CrewSpotCoverage {
  return {
    attendingMembers: [],
    checkedInMembers: [],
    skippingMembers: [],
  };
}
