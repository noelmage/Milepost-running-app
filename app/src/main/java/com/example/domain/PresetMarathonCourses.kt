package com.example.domain

object PresetMarathonCourses {

    private fun buildRoute(coords: List<Pair<Double, Double>>, targetKm: Double = 42.195): List<RoutePoint> {
        if (coords.isEmpty()) return emptyList()
        val rawCumulative = mutableListOf(0.0)
        var sum = 0.0
        for (i in 1 until coords.size) {
            sum += ViewingSpotOptimizer.haversineKm(
                coords[i - 1].first, coords[i - 1].second,
                coords[i].first, coords[i].second
            )
            rawCumulative.add(sum)
        }
        val scale = if (sum > 0.1) targetKm / sum else 1.0
        return coords.mapIndexed { idx, (lat, lng) ->
            RoutePoint(lat = lat, lng = lng, km = (rawCumulative[idx] * scale).coerceAtMost(targetKm))
        }
    }

    val boston = PresetCourse(
        id = "boston",
        name = "Boston Marathon",
        city = "Hopkinton to Back Bay, MA",
        editionNote = "Point-to-point classic via Commuter Rail & Green Line",
        totalDistanceKm = 42.195,
        routePoints = buildRoute(
            listOf(
                42.2287 to -71.5226, // Hopkinton Start
                42.2485 to -71.4840, // Ashland
                42.2793 to -71.4162, // Framingham
                42.2834 to -71.3495, // Natick Center
                42.2968 to -71.3059, // Wellesley College
                42.3100 to -71.2760, // Wellesley Hills
                42.3238 to -71.2580, // Newton Lower Falls
                42.3372 to -71.2360, // Woodland / Comm Ave turn
                42.3396 to -71.2090, // Newton Centre
                42.3418 to -71.1845, // Heartbreak Hill Crest
                42.3395 to -71.1670, // Boston College
                42.3360 to -71.1492, // Cleveland Circle
                42.3408 to -71.1240, // Coolidge Corner
                42.3489 to -71.0950, // Kenmore Square
                42.3502 to -71.0840, // Hereford -> Boylston
                42.3498 to -71.0785  // Copley Square Finish
            )
        ),
        candidateSpots = listOf(
            CandidateSpot("Ashland Clocktower", 5.8, 42.2485, -71.4840, "Relaxed early-mile town stretch with plenty of open curb space.", "Framingham/Worcester Commuter Rail to Ashland (12 min walk).", 1.0),
            CandidateSpot("Framingham Depot", 10.6, 42.2793, -71.4162, "South side by the historic station steps — clear sightline off the turn.", "Framingham/Worcester Commuter Rail stop right on course.", 1.1),
            CandidateSpot("Natick Town Common", 16.1, 42.2834, -71.3495, "Shady lawn along Central St; wide sidewalks with easy coffee access.", "2-minute walk south from Natick Center Commuter Rail.", 1.05),
            CandidateSpot("Wellesley Scream Tunnel", 20.4, 42.2968, -71.3059, "High-energy student wall on right; quieter viewing across Central St.", "Walk 10 min west from Wellesley Square Commuter Rail.", 1.35),
            CandidateSpot("Wellesley Hills Overpass", 23.2, 42.3100, -71.2760, "Much quieter than Wellesley Square with clear downhill sightlines.", "Wellesley Hills Commuter Rail (3 min walk north).", 1.05),
            CandidateSpot("Newton Lower Falls", 25.4, 42.3238, -71.2580, "Uncrowded river crossing just before the steep Route 128 climb.", "Green Line D Branch to Riverside (12 min walk).", 1.0),
            CandidateSpot("Woodland Firehouse Turn", 26.8, 42.3372, -71.2360, "Iconic right turn onto Commonwealth Ave — runners slow down here.", "Green Line D Branch to Woodland Station (4 min walk).", 1.25),
            CandidateSpot("Newton Centre / Carriage Rd", 30.2, 42.3396, -71.2090, "Wide tree-lined median at the start of the Newton Hills; easy viewing.", "Green Line D Branch to Newton Centre (10 min walk north).", 1.15),
            CandidateSpot("Heartbreak Hill Crest", 33.0, 42.3418, -71.1845, "Runners need their biggest boost at the top of the Newton hills.", "Green Line B to Boston College + 12 min walk west.", 1.3),
            CandidateSpot("Cleveland Circle", 35.8, 42.3360, -71.1492, "Wide intersection where B, C, and D trains converge for rapid hops.", "Green Line C (Cleveland Circle) or D (Reservoir).", 1.25),
            CandidateSpot("Coolidge Corner", 38.6, 42.3408, -71.1240, "Beacon St downhill stretch — fast visibility on the north curb.", "Green Line C Branch directly to Coolidge Corner.", 1.2),
            CandidateSpot("Kenmore Square", 40.5, 42.3489, -71.0950, "Electric last-mile roar under the Citgo sign; arrive 20+ min early.", "Green Line B/C/D to Kenmore Station.", 1.35),
            CandidateSpot("Boylston & Exeter", 41.9, 42.3498, -71.0798, "Final 300m sprint toward Copley; deep barricades on both sides.", "Green Line to Copley or Orange Line to Back Bay.", 1.2)
        )
    )

    val nyc = PresetCourse(
        id = "nyc",
        name = "New York City Marathon",
        city = "Five Boroughs, NY",
        editionNote = "Subway-hopping classic across Brooklyn, Queens & Manhattan",
        totalDistanceKm = 42.195,
        routePoints = buildRoute(
            listOf(
                40.6020 to -74.0595, // Staten Island Verrazzano
                40.6185 to -74.0320, // Bay Ridge 4th Ave
                40.6485 to -74.0110, // Sunset Park
                40.6730 to -73.9875, // Park Slope / 4th Ave
                40.6885 to -73.9720, // Fort Greene / Lafayette
                40.7080 to -73.9610, // South Williamsburg
                40.7225 to -73.9545, // McCarren Park / Greenpoint
                40.7425 to -73.9520, // Pulaski Bridge / LIC
                40.7570 to -73.9550, // Queensboro Bridge
                40.7615 to -73.9625, // 1st Ave & 59th St
                40.7800 to -73.9490, // 1st Ave & 90th St
                40.8035 to -73.9320, // Willis Ave Bridge / Bronx
                40.8115 to -73.9275, // South Bronx Loop
                40.8095 to -73.9395, // Madison Ave Bridge
                40.7955 to -73.9495, // 5th Ave & 110th St
                40.7795 to -73.9615, // 5th Ave & 85th St (Met)
                40.7680 to -73.9750, // Central Park South
                40.7725 to -73.9765  // Central Park West Finish
            )
        ),
        candidateSpots = listOf(
            CandidateSpot("Bay Ridge 4th Ave", 6.4, 40.6315, -74.0225, "Broad Brooklyn avenue; stand east side near 77th St for morning sun.", "R train to 77th St or 86th St.", 1.1),
            CandidateSpot("Sunset Park / 45th St", 9.2, 40.6485, -74.0110, "Open sidewalks and neighborhood energy without Park Slope crowds.", "R train to 45th St (right on course).", 1.05),
            CandidateSpot("Park Slope & 9th St", 11.8, 40.6710, -73.9885, "Festive neighborhood cheer zone with wide curb space.", "F/G/R trains to 4th Ave–9th St.", 1.25),
            CandidateSpot("Fort Greene Lafayette", 14.2, 40.6878, -73.9725, "Tree-lined brownstones; quick subway sprint back to Manhattan.", "C train to Lafayette Ave or G to Fulton St.", 1.3),
            CandidateSpot("Williamsburg Bedford Ave", 18.0, 40.7145, -73.9585, "High-energy Brooklyn stretch; runners pass single-file near corners.", "L train to Bedford Ave or G to Metropolitan Ave.", 1.25),
            CandidateSpot("Long Island City / Vernon", 21.8, 40.7445, -73.9530, "Halfway boost in Queens just past Pulaski Bridge — fast E/M/7 escape.", "7 train to Vernon Blvd–Jackson Ave.", 1.15),
            CandidateSpot("1st Ave & 72nd St", 27.2, 40.7678, -73.9570, "Roaring Manhattan welcome after the quiet Queensboro Bridge climb.", "Q train directly to 72nd St (2nd Ave exit).", 1.4),
            CandidateSpot("1st Ave & 96th St", 29.4, 40.7835, -73.9460, "Less congested than the 60s; easy cross-park walk to 5th Ave later!", "Q train to 96th St; 12-min walk west to 5th Ave!", 1.35),
            CandidateSpot("South Bronx / Alexander Ave", 32.8, 40.8085, -73.9275, "Mile 20 wall-breaker! Huge music zone with far fewer barricade queues.", "6 train to 3rd Ave–138th St.", 1.2),
            CandidateSpot("Harlem / Marcus Garvey Park", 35.8, 40.8010, -73.9445, "Wide Fifth Ave blocks with joyous neighborhood cheering and open curb.", "2/3 train to 125th St or 6 to 116th St.", 1.15),
            CandidateSpot("5th Ave & 90th St", 37.8, 40.7838, -73.9580, "Museum Mile uphill — walk straight across from 1st Ave to catch twice!", "4/5/6 train to 86th St or walk west from 1st Ave.", 1.4),
            CandidateSpot("Columbus Circle / CPS", 41.2, 40.7675, -73.9790, "Electric final turn into Central Park; stake a spot 25 min ahead.", "A/B/C/D/1 to 59th St–Columbus Circle.", 1.2)
        )
    )

    val chicago = PresetCourse(
        id = "chicago",
        name = "Chicago Marathon",
        city = "Loop & 29 Neighborhoods, IL",
        editionNote = "Loop-shaped course built for 4–5 CTA L-train cheer hops",
        totalDistanceKm = 42.195,
        routePoints = buildRoute(
            listOf(
                41.8755 to -87.6190, // Grant Park Start
                41.8880 to -87.6245, // State St / River North
                41.9030 to -87.6315, // Old Town / LaSalle
                41.9260 to -87.6380, // Lincoln Park
                41.9475 to -87.6485, // Boystown / Addison Turnaround
                41.9330 to -87.6445, // Lakeview / Broadway
                41.9105 to -87.6365, // Lincoln Park South / Wells
                41.8895 to -87.6340, // River North / Wells
                41.8815 to -87.6510, // West Loop / Adams
                41.8780 to -87.6655, // United Center / West Turn
                41.8685 to -87.6575, // Little Italy / Taylor St
                41.8575 to -87.6565, // Pilsen / 18th St
                41.8528 to -87.6320, // Chinatown / Wentworth
                41.8325 to -87.6245, // Bronzeville / 35th St Turn
                41.8530 to -87.6240, // South Loop / Michigan Ave
                41.8720 to -87.6240  // Mount Roosevelt / Grant Park Finish
            )
        ),
        candidateSpots = listOf(
            CandidateSpot("River North / State St", 4.8, 41.8925, -87.6275, "Dramatic skyline canyon; stay on the east sidewalk for quick L access.", "Red Line to Grand Station.", 1.15),
            CandidateSpot("Gold Coast / LaSalle Dr", 7.6, 41.9065, -87.6328, "Broad residential boulevard — calmer than River North with great sightlines.", "Red Line to Clark/Division (3 min walk).", 1.05),
            CandidateSpot("Lincoln Park / Stockton", 10.2, 41.9225, -87.6350, "Lush park stretch; easy 10-min walk east-west to catch runners returning!", "Brown/Purple Line to Armitage or Sedgwick.", 1.35),
            CandidateSpot("Boystown / Broadway", 13.5, 41.9465, -87.6480, "Famous northern turnaround cheer zone; vibrant crowds and music.", "Red Line directly to Addison Station.", 1.3),
            CandidateSpot("Lakeview / Diversey", 15.8, 41.9330, -87.6445, "Lively café corridor heading south; quick Brown Line hop back downtown.", "Brown/Purple Line to Diversey (5 min walk east).", 1.1),
            CandidateSpot("Old Town / Wells St", 18.2, 41.9095, -87.6350, "Intimate brick-lined street — runners pass close to the curb.", "Brown Line to Sedgwick (2 min walk).", 1.25),
            CandidateSpot("West Loop / Adams St", 23.0, 41.8795, -87.6515, "Halfway boost with plenty of room and neighborhood coffee shops.", "Green/Pink Line to Morgan Station.", 1.2),
            CandidateSpot("Little Italy / Taylor St", 27.6, 41.8690, -87.6575, "Neighborhood bakeries and relaxed curb space right after the west loop.", "Blue Line to Racine or UIC-Halsted (8 min walk).", 1.15),
            CandidateSpot("Pilsen / 18th & Halsted", 30.8, 41.8578, -87.6470, "Unforgettable mariachi & mural cheer zone right before mile 20.", "Pink Line to 18th Station or Bus #8.", 1.35),
            CandidateSpot("Chinatown Gate", 34.4, 41.8528, -87.6320, "Iconic lantern arch; great late-race energy right off the Red Line.", "Red Line to Cermak-Chinatown (1 min walk).", 1.4),
            CandidateSpot("Bronzeville / 35th St", 37.6, 41.8325, -87.6245, "Wide historic boulevard — runners desperately need Mile 23 cheers here!", "Green Line to 35th-Bronzeville-IIT.", 1.2),
            CandidateSpot("Michigan Ave & Roosevelt", 41.5, 41.8675, -87.6242, "Last hill sprint into Grant Park — loudest finish corridor in Chicago.", "Red/Green/Orange Lines to Roosevelt Station.", 1.3)
        )
    )

    val berlin = PresetCourse(
        id = "berlin",
        name = "Berlin Marathon",
        city = "Tiergarten to Brandenburg Gate",
        editionNote = "Fast, flat loop with dense U-Bahn & S-Bahn spectator links",
        totalDistanceKm = 42.195,
        routePoints = buildRoute(
            listOf(
                52.5145 to 13.3501, // Straße des 17. Juni Start
                52.5130 to 13.3210, // Ernst-Reuter-Platz
                52.5235 to 13.3490, // Moabit / Tiergarten North
                52.5260 to 13.3940, // Mitte / Rosenthaler
                52.5170 to 13.4290, // Friedrichshain / Strausberger Platz
                52.4995 to 13.4180, // Kreuzberg / Kottbusser Tor
                52.4910 to 13.3850, // Kreuzberg / Yorkstraße
                52.4820 to 13.3520, // Schöneberg / Innsbrucker Platz
                52.4730 to 13.3140, // Friedenau / Wilder Eber
                52.4875 to 13.3090, // Wilmersdorf / Hohenzollerndamm
                52.5025 to 13.3325, // Kurfürstendamm / Wittenbergplatz
                52.5095 to 13.3760, // Potsdamer Platz
                52.5140 to 13.3925, // Gendarmenmarkt
                52.5168 to 13.3835, // Unter den Linden
                52.5163 to 13.3777  // Brandenburg Gate Finish
            )
        ),
        candidateSpots = listOf(
            CandidateSpot("Ernst-Reuter-Platz", 5.2, 52.5130, 13.3218, "Wide roundabout with unobstructed sightlines across the median.", "U2 directly to Ernst-Reuter-Platz.", 1.15),
            CandidateSpot("Rosenthaler Platz", 8.6, 52.5290, 13.4015, "Trendy Mitte corner with plenty of bakeries and quick U8 access.", "U8 directly to Rosenthaler Platz.", 1.1),
            CandidateSpot("Strausberger Platz", 11.0, 52.5180, 13.4280, "Grand boulevard curve heading south into Kreuzberg.", "U5 to Strausberger Platz.", 1.2),
            CandidateSpot("Kottbusser Tor", 15.8, 52.4990, 13.4182, "Loudest samba drums and street cheers in Berlin.", "U1/U3/U8 directly to Kottbusser Tor.", 1.35),
            CandidateSpot("Yorckstraße Bridges", 18.9, 52.4915, 13.3720, "Quieter rail-arch corridor with fast S-Bahn and U7 connections.", "S1/S2/S25 or U7 to Yorckstraße.", 1.1),
            CandidateSpot("Innsbrucker Platz", 22.4, 52.4785, 13.3440, "Halfway mark energy with easy Ringbahn transfer west.", "S-Bahn Ring S41/S42 or U4 to Innsbrucker Platz.", 1.25),
            CandidateSpot("Wilder Eber", 28.0, 52.4735, 13.3135, "Tree-lined neighborhood turnaround — huge morale lift at 28K.", "U3 to Breitenbachplatz (6 min walk).", 1.2),
            CandidateSpot("Hohenzollerndamm", 31.2, 52.4905, 13.3145, "Spacious residential stretch right as runners hit the 30K mark.", "U3 to Fehrbelliner Platz (4 min walk).", 1.15),
            CandidateSpot("Wittenbergplatz / Ku'damm", 34.5, 52.5020, 13.3430, "Wide KaDeWe plaza — super easy U-Bahn hop straight to the finish.", "U1/U2/U3 directly to Wittenbergplatz.", 1.4),
            CandidateSpot("Potsdamer Platz", 38.6, 52.5095, 13.3760, "Electric 38K roar before the final historic Mitte loop.", "S1/S2/S25 or U2 to Potsdamer Platz.", 1.35),
            CandidateSpot("Gendarmenmarkt", 40.3, 52.5138, 13.3925, "Stunning twin-cathedral square for a dramatic penultimate cheer.", "U2/U6 to Stadtmitte.", 1.2),
            CandidateSpot("Unter den Linden", 41.6, 52.5168, 13.3845, "Final 600m avenue framing the Brandenburg Gate ahead.", "S-Bahn/U5 to Brandenburger Tor.", 1.25)
        )
    )

    val london = PresetCourse(
        id = "london",
        name = "London Marathon",
        city = "Greenwich to The Mall, UK",
        editionNote = "Thames-side classic via DLR, Jubilee & District lines",
        totalDistanceKm = 42.195,
        routePoints = buildRoute(
            listOf(
                51.4735 to 0.0085,  // Blackheath / Greenwich Park Start
                51.4870 to 0.0410,  // Woolwich
                51.4830 to -0.0095, // Cutty Sark Greenwich
                51.4945 to -0.0465, // Surrey Quays / Rotherhithe
                51.5055 to -0.0754, // Tower Bridge
                51.5105 to -0.0565, // The Highway Eastbound
                51.5050 to -0.0195, // Canary Wharf
                51.4895 to -0.0155, // Isle of Dogs South
                51.5085 to -0.0320, // Limehouse
                51.5108 to -0.0620, // The Highway Westbound (Double-sight!)
                51.5095 to -0.0880, // Lower Thames St
                51.5110 to -0.1140, // Victoria Embankment
                51.5010 to -0.1255, // Big Ben / Parliament Sq
                51.5030 to -0.1380  // Birdcage Walk -> The Mall Finish
            )
        ),
        candidateSpots = listOf(
            CandidateSpot("Woolwich Arsenal", 5.6, 51.4895, 0.0680, "Open town square early in the race with easy Elizabeth Line exit.", "Elizabeth Line or DLR to Woolwich.", 1.05),
            CandidateSpot("Cutty Sark Greenwich", 10.5, 51.4828, -0.0095, "Iconic clipper ship backdrop; very busy so stand 200m east on Creek Rd.", "DLR to Cutty Sark (note: expect station exit queues).", 1.25),
            CandidateSpot("Surrey Quays / Canada Water", 14.5, 51.4978, -0.0495, "Quieter residential loop with fast Jubilee Line jump to central London.", "Jubilee Line or Overground to Canada Water.", 1.15),
            CandidateSpot("Rotherhithe / Jamaica Rd", 17.4, 51.4985, -0.0580, "Friendly local pubs and open curb space just before Tower Bridge.", "Jubilee Line to Bermondsey (3 min walk).", 1.25),
            CandidateSpot("Tower Bridge North", 20.1, 51.5082, -0.0740, "World-famous bridge crossing; stand near Tower Hill for fast tube escape.", "Circle/District Line to Tower Hill.", 1.35),
            CandidateSpot("The Highway (Double Cheer!)", 22.0, 51.5106, -0.0575, "See your runner heading OUT at Mile 13.7 AND returning at Mile 21.5!", "DLR or Overground to Shadwell (4 min walk).", 1.5),
            CandidateSpot("Mudchute / Isle of Dogs", 26.8, 51.4910, -0.0145, "Calmer local stretch where runners appreciate a personal cheer at Mile 16–17.", "DLR to Mudchute or Island Gardens.", 1.15),
            CandidateSpot("Canary Wharf Plaza", 29.5, 51.5048, -0.0195, "Skyscraper canyon with cafés and swift Jubilee Line transfer to Westminster.", "Jubilee Line or Elizabeth Line to Canary Wharf.", 1.35),
            CandidateSpot("Limehouse Basin", 33.8, 51.5118, -0.0385, "Energetic boost as runners leave Isle of Dogs toward central London.", "DLR to Limehouse.", 1.2),
            CandidateSpot("Blackfriars Underpass", 37.8, 51.5118, -0.1040, "Less congested than Embankment with great sightlines along the river.", "District/Circle Line or Thameslink to Blackfriars.", 1.2),
            CandidateSpot("Victoria Embankment", 39.6, 51.5105, -0.1165, "Wide riverside straightaway — catch the final 2-mile push.", "District/Circle Line to Temple or Embankment.", 1.35),
            CandidateSpot("Parliament Square", 41.2, 51.5008, -0.1260, "Big Ben backdrop turning onto Birdcage Walk toward The Mall.", "Jubilee/District/Circle to Westminster.", 1.2)
        )
    )

    val rocketCity = PresetCourse(
        id = "rocket_city",
        name = "Rocket City Marathon",
        city = "Huntsville, AL",
        editionNote = "Von Braun Center, Space & Rocket Center, Botanical Garden & indoor finish",
        totalDistanceKm = 42.195,
        routePoints = buildRoute(
            listOf(
                // Start: Monroe St SW outside Von Braun Center (0.0 mi)
                34.7267 to -86.5906,
                // North on Monroe St SW -> Historic Courthouse Square -> Franklin St SE (Twickenham)
                34.7290 to -86.5915,
                34.7306 to -86.5861,
                34.7303 to -86.5851, // Historic Courthouse Square
                34.7282 to -86.5825, // Franklin St SE southbound
                34.7248 to -86.5818, // Franklin St SE & Williams Ave SE
                // Historic Twickenham & Medical District southern loop
                34.7252 to -86.5785, // Adams St SE
                34.7205 to -86.5780, // Adams & Governors Dr SE
                34.7155 to -86.5776, // Whitesburg Dr SE / Medical District
                34.7108 to -86.5775, // Medical District south (Longwood Dr)
                34.7108 to -86.5834, // Gallatin St SW / Lowe Ave
                34.7168 to -86.5832, // Gallatin St northbound
                34.7222 to -86.5828, // Franklin / Gallatin northbound
                34.7255 to -86.5808, // Eustis Ave SE / Franklin St
                34.7282 to -86.5785, // Eustis Ave SE eastbound
                34.7272 to -86.5742, // California St & McClung Ave SE
                // McClung Ave SE -> Blossomwood -> Maple Hill Cemetery -> Monte Sano foothills
                34.7291 to -86.5685, // McClung Ave SE Historic Corridor
                34.72986 to -86.56344, // 1413 McClung Ave SE (Cornerstone)
                34.7308 to -86.5565, // Hermitage / Blossomwood east
                34.7262 to -86.5542, // Maple Hill Cemetery south
                34.7218 to -86.5480, // Governors / Monte Sano foothills south
                34.7268 to -86.5408, // Toll Gate / Monte Sano foothills east
                34.7335 to -86.5408, // Bankhead Pkwy foothills northbound
                34.7395 to -86.5458, // Blossomwood north foothills
                34.7440 to -86.5502, // Oak Park approach
                34.7482 to -86.5517, // 2250 Oakwood Ave NE (Oak Park)
                // Oakwood Ave NE -> Chapman / Gladstone / Five Points loops
                34.7494 to -86.5585, // Oakwood Ave NE westbound
                34.7501 to -86.5665, // Oakwood Ave NE (Five Points North)
                34.7568 to -86.5665, // Chapman Ave / Gladstone north
                34.7570 to -86.5772, // Gladstone west to Andrew Jackson Way
                34.7505 to -86.5770, // Andrew Jackson Way & Oakwood Ave
                34.7458 to -86.5760, // Andrew Jackson Way southbound
                34.7458 to -86.5695, // Wellman Ave NE eastbound
                34.7412 to -86.5695, // Five Points east loop
                34.7412 to -86.5754, // Five Points / Pratt Ave NE east
                34.7393 to -86.5785, // Pratt Ave NE westbound
                34.73907 to -86.58042, // 401 Pratt Ave NE (Five Points)
                // Old Town -> Veterans Park -> Huntsville Depot -> Monroe & Holmes (Mile 14.1)
                34.7386 to -86.5842, // Pratt Ave & Meridian St
                34.7362 to -86.5808, // Old Town / Walker Ave NE
                34.7362 to -86.5764, // Old Town east loop (Walker / Russell)
                34.7326 to -86.5768, // Randolph Ave NE east
                34.7322 to -86.5818, // Randolph Ave / Lincoln St NE
                34.7316 to -86.5842, // Veterans Park / Meridian St
                34.7338 to -86.5846, // Huntsville Depot Museum
                34.7334 to -86.5878, // Holmes Ave NE westbound
                34.73328 to -86.59032, // Monroe St NW & Holmes Ave NW (PCM5+8V8 / Mile 14.1)
                // West on Holmes Ave NW -> Hall Ave / Clinton Ave W -> Campus 805 -> Stovehouse
                34.7322 to -86.5965, // Holmes Ave NW west of Memorial Pkwy
                34.7302 to -86.6022, // Holmes Ave NW & Hall Ave NW
                34.7246 to -86.6020, // Clinton Ave W / Campus 805
                34.7224 to -86.6068, // Campus 805 -> Governors Dr SW
                34.7213 to -86.6123, // 3414 Governors Dr SW (Stovehouse)
                // West along Governors Dr SW / Holmes Ave NW / UAH -> Space & Rocket Center
                34.7213 to -86.6205, // Governors Dr SW westbound
                34.7226 to -86.6285, // Jordan Ln & Holmes Ave NW
                34.7258 to -86.6368, // UAH Campus / Holmes Ave NW
                34.7284 to -86.6428, // UAH North / Ben Graves Dr
                34.7226 to -86.6442, // UAH / Sparkman Dr southbound
                34.7186 to -86.6430, // Sparkman Dr & Technology Dr approach
                34.7142 to -86.6495, // Tranquility Base
                34.7114 to -86.6516, // U.S. Space & Rocket Center (1 Tranquility Base)
                34.7088 to -86.6602, // Space Shuttle / West Space Center loop
                34.7044 to -86.6558, // Aviation Challenge west
                34.7026 to -86.6484, // Aviation Challenge south
                // Huntsville Botanical Garden loop
                34.7052 to -86.6425, // Botanical Garden west entry
                34.7094 to -86.6388, // Botanical Garden north trail
                34.7075 to -86.6341, // Huntsville Botanical Garden (4747 Bob Wallace Ave SW)
                34.7038 to -86.6306, // Botanical Garden south loop
                34.7042 to -86.6360, // Botanical Garden return
                34.7088 to -86.6295, // Bob Wallace Ave SW eastbound
                // Bob Wallace Ave SW -> Patton Rd -> Triana Blvd -> Lowe Mill -> Big Spring -> Finish
                34.7095 to -86.6180, // Bob Wallace Ave & Merrimack
                34.7082 to -86.6115, // Bob Wallace Ave SW & Patton Rd SW
                34.7088 to -86.6052, // Bob Wallace Ave eastbound
                34.7116 to -86.6012, // Triana Blvd northbound
                34.7151 to -86.5970, // Lowe Mill / 2211 Seminole Dr SW
                34.7198 to -86.5934, // Triana / Governors approach
                34.7221 to -86.5895, // St Clair Ave SW / Library corridor
                34.7266 to -86.5886, // Big Spring Park south entry
                34.7294 to -86.5882, // Big Spring Park lagoon east
                34.7294 to -86.5905, // Big Spring Park / Church St
                34.7276 to -86.5904, // Monroe St final stretch
                34.7262 to -86.5912  // Von Braun Center South Hall Indoor Finish
            )
        ),
        candidateSpots = listOf(
            CandidateSpot("Start Line — Monroe St (VBC)", 0.1, 34.7267, -86.5906, "Official start line on Monroe St outside Von Braun Center between Clinton & Williams.", "Park once at VBC parking decks for start, Mile 14 & indoor finish.", 1.2, "700 Monroe St SW, Huntsville, AL 35801"),
            CandidateSpot("McClung Ave SE (1413 McClung)", 7.7, 34.72986, -86.56344, "Tree-lined historic district by Cornerstone with relaxed neighborhood curb viewing.", "Easy neighborhood side-street parking east of California St.", 1.15, "1413 McClung Ave SE, Huntsville, AL 35801"),
            CandidateSpot("Oakwood Ave & Oak Park", 13.1, 34.7482, -86.5517, "Quiet scenic foothill stretch by Oak Park — far less crowded with open curb space.", "Park along Oak Park side streets off Oakwood Ave NE.", 1.1, "2250 Oakwood Ave NE, Huntsville, AL 35801"),
            CandidateSpot("Five Points & Pratt Ave", 19.9, 34.73907, -86.58042, "Lively Five Points stretch heading west toward Old Town and the Huntsville Depot.", "Easy access from I-565 Exit 19C / Meridian St.", 1.15, "401 Pratt Ave NE, Huntsville, AL 35801"),
            CandidateSpot("Monroe St & Holmes Ave (Mile 14.1)", 22.7, 34.73328, -86.59032, "Prime downtown transition right as runners turn west onto Holmes Ave toward Campus 805.", "Park once at VBC / Clinton Ave Garage for start, Mile 14 & finish.", 1.45, "Monroe St NW & Holmes Ave NW, Huntsville, AL 35801"),
            CandidateSpot("Stovehouse / Governors Dr", 25.8, 34.7213, -86.6123, "Lively patio district on Governors Dr SW with great coffee, food, and parking.", "Drive west on Governors Dr or park in Stovehouse lot.", 1.35, "3414 Governors Dr SW, Huntsville, AL 35805"),
            CandidateSpot("Holmes Ave & UAH", 28.5, 34.7258, -86.6368, "Spacious university stretch before the rocket center — easy parking off Sparkman.", "Park in campus peripheral lots along Holmes Ave or Technology Dr.", 1.1, "Holmes Ave NW & Sparkman Dr NW, Huntsville, AL 35805"),
            CandidateSpot("U.S. Space & Rocket Center", 31.4, 34.7114, -86.6516, "Signature Saturn V rocket backdrop — unbeatable race-day photo spot!", "Access via I-565 Exit 15 (Sparkman / Space & Rocket Center parking).", 1.45, "1 Tranquility Base, Huntsville, AL 35805"),
            CandidateSpot("Huntsville Botanical Garden", 34.1, 34.7075, -86.6341, "Crucial Mile 21 boost through the rolling garden hills when runners dig deep.", "5-min drive east from Space & Rocket Center off Bob Wallace Ave.", 1.35, "4747 Bob Wallace Ave SW, Huntsville, AL 35805"),
            CandidateSpot("Bob Wallace Ave & Patton Rd", 37.8, 34.7082, -86.6115, "Wide late-race corridor along Bob Wallace Ave SW heading east toward Triana Blvd.", "Easy parking along Bob Wallace Ave SW / Patton Rd lots.", 1.2, "Bob Wallace Ave SW & Patton Rd SW, Huntsville, AL 35805"),
            CandidateSpot("Lowe Mill / Seminole Dr", 39.7, 34.7151, -86.5970, "Artsy neighborhood Mile 24.7 boost just 5 minutes from the finish.", "Park in Lowe Mill lot on Seminole Dr.", 1.2, "2211 Seminole Dr SW, Huntsville, AL 35805"),
            CandidateSpot("Big Spring Park", 41.7, 34.7294, -86.5882, "Scenic final half-mile around the lagoon before heading inside the arena.", "Walk north from VBC South Hall or St Clair Ave parking.", 1.35, "200 Church St SW, Huntsville, AL 35801"),
            CandidateSpot("VBC South Hall Indoor Finish", 42.1, 34.7262, -86.5912, "Warm indoor finish hall with jumbotrons, announcers, and electric crowd energy!", "Enter Von Braun Center South Hall spectator entrance off Monroe St.", 1.4, "700 Monroe St SW, Huntsville, AL 35801")
        )
    )

    val all: List<PresetCourse> = listOf(rocketCity, boston, nyc, chicago, berlin, london)

    fun findById(id: String): PresetCourse? = all.firstOrNull { it.id == id }
}
