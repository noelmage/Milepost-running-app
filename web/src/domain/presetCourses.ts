import { CandidateSpot, CheerPlan, PresetCourse, RoutePoint, ViewingSpot } from './models';
import { haversineKm } from './paceEngine';

function buildRoute(coords: [number, number][], targetKm = 42.195): RoutePoint[] {
  if (coords.length === 0) return [];
  const rawCumulative: number[] = [0.0];
  let sum = 0.0;
  for (let i = 1; i < coords.length; i++) {
    sum += haversineKm(coords[i - 1][0], coords[i - 1][1], coords[i][0], coords[i][1]);
    rawCumulative.push(sum);
  }
  const scale = sum > 0.1 ? targetKm / sum : 1.0;
  return coords.map(([lat, lng], idx) => ({
    lat,
    lng,
    km: Math.min(rawCumulative[idx] * scale, targetKm),
  }));
}

function spot(
  name: string,
  distanceKm: number,
  latitude: number,
  longitude: number,
  crowdNote: string,
  transitTip: string,
  priorityScore = 1.0,
  address = '',
): CandidateSpot {
  return { name, distanceKm, latitude, longitude, crowdNote, transitTip, priorityScore, address };
}

export const BOSTON_COURSE: PresetCourse = {
  id: 'boston',
  name: 'Boston Marathon',
  city: 'Hopkinton to Back Bay, MA',
  editionNote: 'Point-to-point classic via Commuter Rail & Green Line',
  totalDistanceKm: 42.195,
  routePoints: buildRoute([
    [42.2287, -71.5226],
    [42.2485, -71.4840],
    [42.2793, -71.4162],
    [42.2834, -71.3495],
    [42.2968, -71.3059],
    [42.3100, -71.2760],
    [42.3238, -71.2580],
    [42.3372, -71.2360],
    [42.3396, -71.2090],
    [42.3418, -71.1845],
    [42.3395, -71.1670],
    [42.3360, -71.1492],
    [42.3408, -71.1240],
    [42.3489, -71.0950],
    [42.3502, -71.0840],
    [42.3498, -71.0785],
  ]),
  candidateSpots: [
    spot('Framingham Depot', 10.6, 42.2793, -71.4162, 'South side by the historic station steps — clear sightline off the turn.', 'Framingham/Worcester Commuter Rail stop right on course.', 1.1),
    spot('Natick Town Common', 16.1, 42.2834, -71.3495, 'Shady lawn along Central St; wide sidewalks with easy coffee access.', '2-minute walk south from Natick Center Commuter Rail.', 1.05),
    spot('Wellesley Scream Tunnel', 20.4, 42.2968, -71.3059, 'High-energy student wall on right; quieter viewing across Central St.', 'Walk 10 min west from Wellesley Square Commuter Rail.', 1.35),
    spot('Woodland Firehouse Turn', 26.8, 42.3372, -71.2360, 'Iconic right turn onto Commonwealth Ave — runners slow down here.', 'Green Line D Branch to Woodland Station (4 min walk).', 1.25),
    spot('Heartbreak Hill Crest', 33.0, 42.3418, -71.1845, 'Runners need their biggest boost at the top of the Newton hills.', 'Green Line B to Boston College + 12 min walk west.', 1.3),
    spot('Cleveland Circle', 35.8, 42.3360, -71.1492, 'Wide intersection where B, C, and D trains converge for rapid hops.', 'Green Line C (Cleveland Circle) or D (Reservoir).', 1.25),
    spot('Coolidge Corner', 38.6, 42.3408, -71.1240, 'Beacon St downhill stretch — fast visibility on the north curb.', 'Green Line C Branch directly to Coolidge Corner.', 1.2),
    spot('Kenmore Square', 40.5, 42.3489, -71.0950, 'Electric last-mile roar under the Citgo sign; arrive 20+ min early.', 'Green Line B/C/D to Kenmore Station.', 1.35),
    spot('Boylston & Exeter', 41.9, 42.3498, -71.0798, 'Final 300m sprint toward Copley; deep barricades on both sides.', 'Green Line to Copley or Orange Line to Back Bay.', 1.2),
  ],
};

export const NYC_COURSE: PresetCourse = {
  id: 'nyc',
  name: 'New York City Marathon',
  city: 'Five Boroughs, NY',
  editionNote: 'Subway-hopping classic across Brooklyn, Queens & Manhattan',
  totalDistanceKm: 42.195,
  routePoints: buildRoute([
    [40.6020, -74.0595],
    [40.6185, -74.0320],
    [40.6485, -74.0110],
    [40.6730, -73.9875],
    [40.6885, -73.9720],
    [40.7080, -73.9610],
    [40.7225, -73.9545],
    [40.7425, -73.9520],
    [40.7570, -73.9550],
    [40.7615, -73.9625],
    [40.7800, -73.9490],
    [40.8035, -73.9320],
    [40.8115, -73.9275],
    [40.8095, -73.9395],
    [40.7955, -73.9495],
    [40.7795, -73.9615],
    [40.7680, -73.9750],
    [40.7725, -73.9765],
  ]),
  candidateSpots: [
    spot('Bay Ridge 4th Ave', 6.4, 40.6315, -74.0225, 'Broad Brooklyn avenue; stand east side near 77th St for morning sun.', 'R train to 77th St or 86th St.', 1.1),
    spot('Park Slope & 9th St', 11.8, 40.6710, -73.9885, 'Festive neighborhood cheer zone with wide curb space.', 'F/G/R trains to 4th Ave–9th St.', 1.25),
    spot('Fort Greene Lafayette', 14.2, 40.6878, -73.9725, 'Tree-lined brownstones; quick subway sprint back to Manhattan.', 'C train to Lafayette Ave or G to Fulton St.', 1.3),
    spot('Williamsburg Bedford Ave', 18.0, 40.7145, -73.9585, 'High-energy Brooklyn stretch; runners pass single-file near corners.', 'L train to Bedford Ave or G to Metropolitan Ave.', 1.25),
    spot('1st Ave & 72nd St', 27.2, 40.7678, -73.9570, 'Roaring Manhattan welcome after the quiet Queensboro Bridge climb.', 'Q train directly to 72nd St (2nd Ave exit).', 1.4),
    spot('1st Ave & 96th St', 29.4, 40.7835, -73.9460, 'Less congested than the 60s; easy cross-park walk to 5th Ave later!', 'Q train to 96th St; 12-min walk west to 5th Ave!', 1.35),
    spot('5th Ave & 90th St', 37.8, 40.7838, -73.9580, 'Museum Mile uphill — walk straight across from 1st Ave to catch twice!', '4/5/6 train to 86th St or walk west from 1st Ave.', 1.4),
    spot('Columbus Circle / CPS', 41.2, 40.7675, -73.9790, 'Electric final turn into Central Park; stake a spot 25 min ahead.', 'A/B/C/D/1 to 59th St–Columbus Circle.', 1.2),
  ],
};

export const CHICAGO_COURSE: PresetCourse = {
  id: 'chicago',
  name: 'Chicago Marathon',
  city: 'Loop & 29 Neighborhoods, IL',
  editionNote: 'Loop-shaped course built for 4–5 CTA L-train cheer hops',
  totalDistanceKm: 42.195,
  routePoints: buildRoute([
    [41.8755, -87.6190],
    [41.8880, -87.6245],
    [41.9030, -87.6315],
    [41.9260, -87.6380],
    [41.9475, -87.6485],
    [41.9330, -87.6445],
    [41.9105, -87.6365],
    [41.8895, -87.6340],
    [41.8815, -87.6510],
    [41.8780, -87.6655],
    [41.8685, -87.6575],
    [41.8575, -87.6565],
    [41.8528, -87.6320],
    [41.8325, -87.6245],
    [41.8530, -87.6240],
    [41.8720, -87.6240],
  ]),
  candidateSpots: [
    spot('River North / State St', 4.8, 41.8925, -87.6275, 'Dramatic skyline canyon; stay on the east sidewalk for quick L access.', 'Red Line to Grand Station.', 1.15),
    spot('Lincoln Park / Stockton', 10.2, 41.9225, -87.6350, 'Lush park stretch; easy 10-min walk east-west to catch runners returning!', 'Brown/Purple Line to Armitage or Sedgwick.', 1.35),
    spot('Boystown / Broadway', 13.5, 41.9465, -87.6480, 'Famous northern turnaround cheer zone; vibrant crowds and music.', 'Red Line directly to Addison Station.', 1.3),
    spot('Old Town / Wells St', 18.2, 41.9095, -87.6350, 'Intimate brick-lined street — runners pass close to the curb.', 'Brown Line to Sedgwick (2 min walk).', 1.25),
    spot('West Loop / Adams St', 23.0, 41.8795, -87.6515, 'Halfway boost with plenty of room and neighborhood coffee shops.', 'Green/Pink Line to Morgan Station.', 1.2),
    spot('Pilsen / 18th & Halsted', 30.8, 41.8578, -87.6470, 'Unforgettable mariachi & mural cheer zone right before mile 20.', 'Pink Line to 18th Station or Bus #8.', 1.35),
    spot('Chinatown Gate', 34.4, 41.8528, -87.6320, 'Iconic lantern arch; great late-race energy right off the Red Line.', 'Red Line to Cermak-Chinatown (1 min walk).', 1.4),
    spot('Michigan Ave & Roosevelt', 41.5, 41.8675, -87.6242, 'Last hill sprint into Grant Park — loudest finish corridor in Chicago.', 'Red/Green/Orange Lines to Roosevelt Station.', 1.3),
  ],
};

export const BERLIN_COURSE: PresetCourse = {
  id: 'berlin',
  name: 'Berlin Marathon',
  city: 'Tiergarten to Brandenburg Gate',
  editionNote: 'Fast, flat loop with dense U-Bahn & S-Bahn spectator links',
  totalDistanceKm: 42.195,
  routePoints: buildRoute([
    [52.5145, 13.3501],
    [52.5130, 13.3210],
    [52.5235, 13.3490],
    [52.5260, 13.3940],
    [52.5170, 13.4290],
    [52.4995, 13.4180],
    [52.4910, 13.3850],
    [52.4820, 13.3520],
    [52.4730, 13.3140],
    [52.4875, 13.3090],
    [52.5025, 13.3325],
    [52.5095, 13.3760],
    [52.5140, 13.3925],
    [52.5168, 13.3835],
    [52.5163, 13.3777],
  ]),
  candidateSpots: [
    spot('Ernst-Reuter-Platz', 5.2, 52.5130, 13.3218, 'Wide roundabout with unobstructed sightlines across the median.', 'U2 directly to Ernst-Reuter-Platz.', 1.15),
    spot('Strausberger Platz', 11.0, 52.5180, 13.4280, 'Grand boulevard curve heading south into Kreuzberg.', 'U5 to Strausberger Platz.', 1.2),
    spot('Kottbusser Tor', 15.8, 52.4990, 13.4182, 'Loudest samba drums and street cheers in Berlin.', 'U1/U3/U8 directly to Kottbusser Tor.', 1.35),
    spot('Innsbrucker Platz', 22.4, 52.4785, 13.3440, 'Halfway mark energy with easy Ringbahn transfer west.', 'S-Bahn Ring S41/S42 or U4 to Innsbrucker Platz.', 1.25),
    spot('Wilder Eber', 28.0, 52.4735, 13.3135, 'Tree-lined neighborhood turnaround — huge morale lift at 28K.', 'U3 to Breitenbachplatz (6 min walk).', 1.2),
    spot("Wittenbergplatz / Ku'damm", 34.5, 52.5020, 13.3430, 'Wide KaDeWe plaza — super easy U-Bahn hop straight to the finish.', 'U1/U2/U3 directly to Wittenbergplatz.', 1.4),
    spot('Potsdamer Platz', 38.6, 52.5095, 13.3760, 'Electric 38K roar before the final historic Mitte loop.', 'S1/S2/S25 or U2 to Potsdamer Platz.', 1.35),
    spot('Unter den Linden', 41.6, 52.5168, 13.3845, 'Final 600m avenue framing the Brandenburg Gate ahead.', 'S-Bahn/U5 to Brandenburger Tor.', 1.25),
  ],
};

export const LONDON_COURSE: PresetCourse = {
  id: 'london',
  name: 'London Marathon',
  city: 'Greenwich to The Mall, UK',
  editionNote: 'Thames-side classic via DLR, Jubilee & District lines',
  totalDistanceKm: 42.195,
  routePoints: buildRoute([
    [51.4735, 0.0085],
    [51.4870, 0.0410],
    [51.4830, -0.0095],
    [51.4945, -0.0465],
    [51.5055, -0.0754],
    [51.5105, -0.0565],
    [51.5050, -0.0195],
    [51.4895, -0.0155],
    [51.5085, -0.0320],
    [51.5108, -0.0620],
    [51.5095, -0.0880],
    [51.5110, -0.1140],
    [51.5010, -0.1255],
    [51.5030, -0.1380],
  ]),
  candidateSpots: [
    spot('Cutty Sark Greenwich', 10.5, 51.4828, -0.0095, 'Iconic clipper ship backdrop; very busy so stand 200m east on Creek Rd.', 'DLR to Cutty Sark (note: expect station exit queues).', 1.25),
    spot('Rotherhithe / Jamaica Rd', 17.4, 51.4985, -0.0580, 'Friendly local pubs and open curb space just before Tower Bridge.', 'Jubilee Line to Bermondsey (3 min walk).', 1.25),
    spot('Tower Bridge North', 20.1, 51.5082, -0.0740, 'World-famous bridge crossing; stand near Tower Hill for fast tube escape.', 'Circle/District Line to Tower Hill.', 1.35),
    spot('The Highway (Double Cheer!)', 22.0, 51.5106, -0.0575, 'See your runner heading OUT at Mile 13.7 AND returning at Mile 21.5!', 'DLR or Overground to Shadwell (4 min walk).', 1.5),
    spot('Canary Wharf Plaza', 29.5, 51.5048, -0.0195, 'Skyscraper canyon with cafés and swift Jubilee Line transfer to Westminster.', 'Jubilee Line or Elizabeth Line to Canary Wharf.', 1.35),
    spot('Limehouse Basin', 33.8, 51.5118, -0.0385, 'Energetic boost as runners leave Isle of Dogs toward central London.', 'DLR to Limehouse.', 1.2),
    spot('Victoria Embankment', 39.6, 51.5105, -0.1165, 'Wide riverside straightaway — catch the final 2-mile push.', 'District/Circle Line to Temple or Embankment.', 1.35),
    spot('Parliament Square', 41.2, 51.5008, -0.1260, 'Big Ben backdrop turning onto Birdcage Walk toward The Mall.', 'Jubilee/District/Circle to Westminster.', 1.2),
  ],
};

export const ROCKET_CITY_COURSE: PresetCourse = {
  id: 'rocket_city',
  name: 'Rocket City Marathon',
  city: 'Huntsville, AL',
  editionNote: 'Von Braun Center, Space & Rocket Center, Botanical Garden & indoor finish',
  totalDistanceKm: 42.195,
  routePoints: buildRoute([
    // Start: Monroe St SW outside Von Braun Center (0.0 mi)
    [34.7267, -86.5906],
    // North on Monroe St SW -> Historic Courthouse Square -> Franklin St SE (Twickenham)
    [34.7290, -86.5915],
    [34.7306, -86.5861],
    [34.7303, -86.5851],
    [34.7282, -86.5825],
    [34.7248, -86.5818],
    // Historic Twickenham & Medical District southern loop
    [34.7252, -86.5785],
    [34.7205, -86.5780],
    [34.7155, -86.5776],
    [34.7108, -86.5775],
    [34.7108, -86.5834],
    [34.7168, -86.5832],
    [34.7222, -86.5828],
    [34.7255, -86.5808],
    [34.7282, -86.5785],
    [34.7272, -86.5742],
    // McClung Ave SE -> Blossomwood -> Maple Hill Cemetery -> Monte Sano foothills
    [34.7291, -86.5685],
    [34.72986, -86.56344],
    [34.7308, -86.5565],
    [34.7262, -86.5542],
    [34.7218, -86.5480],
    [34.7268, -86.5408],
    [34.7335, -86.5408],
    [34.7395, -86.5458],
    [34.7440, -86.5502],
    [34.7482, -86.5517],
    // Oakwood Ave NE -> Chapman / Gladstone / Five Points loops
    [34.7494, -86.5585],
    [34.7501, -86.5665],
    [34.7568, -86.5665],
    [34.7570, -86.5772],
    [34.7505, -86.5770],
    [34.7458, -86.5760],
    [34.7458, -86.5695],
    [34.7412, -86.5695],
    [34.7412, -86.5754],
    [34.7393, -86.5785],
    [34.73907, -86.58042],
    // Old Town -> Veterans Park -> Huntsville Depot -> Monroe & Holmes (Mile 14.1)
    [34.7386, -86.5842],
    [34.7362, -86.5808],
    [34.7362, -86.5764],
    [34.7326, -86.5768],
    [34.7322, -86.5818],
    [34.7316, -86.5842],
    [34.7338, -86.5846],
    [34.7334, -86.5878],
    [34.73328, -86.59032],
    // West on Holmes Ave NW -> Hall Ave / Clinton Ave W -> Campus 805 -> Stovehouse
    [34.7322, -86.5965],
    [34.7302, -86.6022],
    [34.7246, -86.6020],
    [34.7224, -86.6068],
    [34.7213, -86.6123],
    // West along Governors Dr SW / Holmes Ave NW / UAH -> Space & Rocket Center
    [34.7213, -86.6205],
    [34.7226, -86.6285],
    [34.7258, -86.6368],
    [34.7284, -86.6428],
    [34.7226, -86.6442],
    [34.7186, -86.6430],
    [34.7142, -86.6495],
    [34.7114, -86.6516],
    [34.7088, -86.6602],
    [34.7044, -86.6558],
    [34.7026, -86.6484],
    // Huntsville Botanical Garden loop
    [34.7052, -86.6425],
    [34.7094, -86.6388],
    [34.7075, -86.6341],
    [34.7038, -86.6306],
    [34.7042, -86.6360],
    [34.7088, -86.6295],
    // Bob Wallace Ave SW -> Patton Rd -> Triana Blvd -> Lowe Mill -> Big Spring -> Finish
    [34.7095, -86.6180],
    [34.7082, -86.6115],
    [34.7088, -86.6052],
    [34.7116, -86.6012],
    [34.7151, -86.5970],
    [34.7198, -86.5934],
    [34.7221, -86.5895],
    [34.7266, -86.5886],
    [34.7294, -86.5882],
    [34.7294, -86.5905],
    [34.7276, -86.5904],
    [34.7262, -86.5912],
  ]),
  candidateSpots: [
    spot('Start Line — Monroe St (VBC)', 0.1, 34.7267, -86.5906, 'Official start line on Monroe St outside Von Braun Center between Clinton & Williams.', 'Park once at VBC parking decks for start, Mile 14 & indoor finish.', 1.2, '700 Monroe St SW, Huntsville, AL 35801'),
    spot('McClung Ave SE (1413 McClung)', 7.7, 34.72986, -86.56344, 'Tree-lined historic district by Cornerstone with relaxed neighborhood curb viewing.', 'Easy neighborhood side-street parking east of California St.', 1.15, '1413 McClung Ave SE, Huntsville, AL 35801'),
    spot('Oakwood Ave & Oak Park', 13.1, 34.7482, -86.5517, 'Quiet scenic foothill stretch by Oak Park — far less crowded with open curb space.', 'Park along Oak Park side streets off Oakwood Ave NE.', 1.1, '2250 Oakwood Ave NE, Huntsville, AL 35801'),
    spot('Five Points & Pratt Ave', 19.9, 34.73907, -86.58042, 'Lively Five Points stretch heading west toward Old Town and the Huntsville Depot.', 'Easy access from I-565 Exit 19C / Meridian St.', 1.15, '401 Pratt Ave NE, Huntsville, AL 35801'),
    spot('Monroe St & Holmes Ave (Mile 14.1)', 22.7, 34.73328, -86.59032, 'Prime downtown transition right as runners turn west onto Holmes Ave toward Campus 805.', 'Park once at VBC / Clinton Ave Garage for start, Mile 14 & finish.', 1.45, 'Monroe St NW & Holmes Ave NW, Huntsville, AL 35801'),
    spot('Stovehouse / Governors Dr', 25.8, 34.7213, -86.6123, 'Lively patio district on Governors Dr SW with great coffee, food, and parking.', 'Drive west on Governors Dr or park in Stovehouse lot.', 1.35, '3414 Governors Dr SW, Huntsville, AL 35805'),
    spot('Holmes Ave & UAH', 28.5, 34.7258, -86.6368, 'Spacious university stretch before the rocket center — easy parking off Sparkman.', 'Park in campus peripheral lots along Holmes Ave or Technology Dr.', 1.1, 'Holmes Ave NW & Sparkman Dr NW, Huntsville, AL 35805'),
    spot('U.S. Space & Rocket Center', 31.4, 34.7114, -86.6516, 'Signature Saturn V rocket backdrop — unbeatable race-day photo spot!', 'Access via I-565 Exit 15 (Sparkman / Space & Rocket Center parking).', 1.45, '1 Tranquility Base, Huntsville, AL 35805'),
    spot('Huntsville Botanical Garden', 34.1, 34.7075, -86.6341, 'Crucial Mile 21 boost through the rolling garden hills when runners dig deep.', '5-min drive east from Space & Rocket Center off Bob Wallace Ave.', 1.35, '4747 Bob Wallace Ave SW, Huntsville, AL 35805'),
    spot('Bob Wallace Ave & Patton Rd', 37.8, 34.7082, -86.6115, 'Wide late-race corridor along Bob Wallace Ave SW heading east toward Triana Blvd.', 'Easy parking along Bob Wallace Ave SW / Patton Rd lots.', 1.2, 'Bob Wallace Ave SW & Patton Rd SW, Huntsville, AL 35805'),
    spot('Lowe Mill / Seminole Dr', 39.7, 34.7151, -86.5970, 'Artsy neighborhood Mile 24.7 boost just 5 minutes from the finish.', 'Park in Lowe Mill lot on Seminole Dr.', 1.2, '2211 Seminole Dr SW, Huntsville, AL 35805'),
    spot('Big Spring Park', 41.7, 34.7294, -86.5882, 'Scenic final half-mile around the lagoon before heading inside the arena.', 'Walk north from VBC South Hall or St Clair Ave parking.', 1.35, '200 Church St SW, Huntsville, AL 35801'),
    spot('VBC South Hall Indoor Finish', 42.1, 34.7262, -86.5912, 'Warm indoor finish hall with jumbotrons, announcers, and electric crowd energy!', 'Enter Von Braun Center South Hall spectator entrance off Monroe St.', 1.4, '700 Monroe St SW, Huntsville, AL 35801'),
  ],
};

export const PRESET_COURSES: PresetCourse[] = [
  ROCKET_CITY_COURSE,
  BOSTON_COURSE,
  NYC_COURSE,
  CHICAGO_COURSE,
  BERLIN_COURSE,
  LONDON_COURSE,
];

export function findPresetCourseById(id: string): PresetCourse | null {
  return PRESET_COURSES.find((c) => c.id === id) ?? null;
}

export function resolvePlanRoutePoints(plan: CheerPlan): RoutePoint[] {
  if (plan.courseSource === 'PRESET' && plan.presetCourseId) {
    const preset = findPresetCourseById(plan.presetCourseId);
    if (preset && preset.routePoints.length >= 2) {
      return preset.routePoints;
    }
  }
  if (plan.routePoints.length >= 2) return plan.routePoints;
  return findPresetCourseById(plan.presetCourseId)?.routePoints ?? PRESET_COURSES[0].routePoints;
}

export function resolveSpotNavigationAddress(plan: CheerPlan, spot: ViewingSpot): string {
  const preset = plan.presetCourseId ? findPresetCourseById(plan.presetCourseId) : null;
  const explicit = (spot.address ?? '').trim();
  if (explicit.length > 0) {
    if (!explicit.includes(',') && preset?.city) {
      return `${explicit}, ${preset.city}`;
    }
    return explicit;
  }
  if (!preset) return '';
  const trimmedName = spot.name.trim().toLowerCase();
  const byName = preset.candidateSpots.find(
    (c) => (c.address ?? '').trim().length > 0 && c.name.trim().toLowerCase() === trimmedName,
  );
  if (byName?.address) return byName.address;

  let bestAddr = '';
  let bestDistKm = Infinity;
  for (const c of preset.candidateSpots) {
    if (!(c.address ?? '').trim()) continue;
    const d = haversineKm(c.latitude, c.longitude, spot.latitude, spot.longitude);
    if (d < bestDistKm) {
      bestDistKm = d;
      bestAddr = c.address!.trim();
    }
  }
  return bestDistKm < 0.15 ? bestAddr : '';
}
