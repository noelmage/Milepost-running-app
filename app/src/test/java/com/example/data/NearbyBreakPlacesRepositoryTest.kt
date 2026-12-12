package com.example.data

import com.example.domain.BreakCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NearbyBreakPlacesRepositoryTest {

    @Test
    fun parsesClassifiesDeduplicatesAndSortsOverpassBreakPlaces() {
        val sampleJson = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 101,
                  "lat": 42.3490,
                  "lon": -71.0770,
                  "tags": {
                    "amenity": "cafe",
                    "name": "Tatte Bakery",
                    "addr:housenumber": "399",
                    "addr:street": "Boylston St"
                  }
                },
                {
                  "type": "way",
                  "id": 102,
                  "center": { "lat": 42.3491, "lon": -71.0771 },
                  "tags": {
                    "shop": "bakery",
                    "name": "Tatte Bakery"
                  }
                },
                {
                  "type": "node",
                  "id": 103,
                  "lat": 42.3502,
                  "lon": -71.0790,
                  "tags": {
                    "amenity": "restaurant",
                    "name": "Saltie Girl",
                    "cuisine": "seafood"
                  }
                },
                {
                  "type": "node",
                  "id": 104,
                  "lat": 42.3495,
                  "lon": -71.0785,
                  "tags": {
                    "amenity": "pub",
                    "name": "McGreevy's"
                  }
                },
                {
                  "type": "way",
                  "id": 105,
                  "center": { "lat": 42.3510, "lon": -71.0760 },
                  "tags": {
                    "leisure": "park",
                    "name": "Copley Square Park"
                  }
                },
                {
                  "type": "node",
                  "id": 106,
                  "lat": 42.3489,
                  "lon": -71.0768,
                  "tags": {
                    "amenity": "toilets"
                  }
                },
                {
                  "type": "node",
                  "id": 107,
                  "lat": 42.3492,
                  "lon": -71.0772,
                  "tags": {
                    "amenity": "cafe"
                  }
                }
              ]
            }
        """.trimIndent()

        val places = NearbyBreakPlacesRepository.parseOverpassJson(
            rawJson = sampleJson,
            anchorLat = 42.3489,
            anchorLng = -71.0767
        )

        // Should have 5 distinct places: Public Restroom, Tatte Bakery (deduped), McGreevy's, Saltie Girl, Copley Square Park
        // Unnamed cafe (107) should be skipped
        assertEquals(5, places.size)
        assertEquals(1, places.count { it.name == "Tatte Bakery" })

        val tatte = places.first { it.name == "Tatte Bakery" }
        assertEquals(BreakCategory.COFFEE, tatte.category)
        assertTrue(tatte.subtitle.contains("399 Boylston St"))

        val saltie = places.first { it.name == "Saltie Girl" }
        assertEquals(BreakCategory.FOOD, saltie.category)
        assertTrue(saltie.subtitle.contains("Seafood"))

        val pub = places.first { it.name == "McGreevy's" }
        assertEquals(BreakCategory.REGROUP, pub.category)

        val park = places.first { it.name == "Copley Square Park" }
        assertEquals(BreakCategory.REST, park.category)

        val restroom = places.first { it.name == "Public Restroom" }
        assertEquals(BreakCategory.REST, restroom.category)

        // Sorted closest first
        assertTrue(places.first().distanceMeters <= places.last().distanceMeters)
    }
}
