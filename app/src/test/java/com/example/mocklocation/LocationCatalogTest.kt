package com.example.mocklocation

import org.junit.Assert.*
import org.junit.Test

class LocationCatalogTest {
    private val office = Coordinates(25.03, 121.56)
    private val home = Coordinates(22.73, 120.32)

    @Test fun addingTrimsNamesAndKeepsOriginalImmutable() {
        val original = LocationCatalog()
        val next = original.save(null, "  公司  ", office)
        assertTrue(original.locations.isEmpty())
        assertEquals("公司", next.locations.single().name)
        assertTrue(next.locations.single().id.isNotBlank())
    }

    @Test fun updateAndDeleteTargetIdAndSurvivePersistence() {
        val original = LocationCatalog().save(null, "公司", office).save(null, "住家", home)
        val id = original.locations.first().id
        val edited = original.save(id, "新公司", Coordinates(24.0, 120.0))
        val reloaded = LocationCodec.decode(LocationCodec.encode(edited))
        assertEquals(edited.locations, reloaded.locations)
        assertEquals(id, reloaded.locations.first().id)
        assertEquals("新公司", reloaded.locations.first().name)
        assertEquals(listOf(original.locations.last()), reloaded.delete(id).locations)
    }

    @Test fun duplicateNamesIgnoreCaseAndSurroundingSpaces() {
        val catalog = LocationCatalog().save(null, "Office", office)
        expectProblem(LocationProblem.DUPLICATE_NAME) { catalog.save(null, " office ", home) }
    }

    @Test fun duplicateCoordinatesCannotBeAddedUnderAnotherName() {
        val catalog = LocationCatalog().save(null, "公司", office)
        expectProblem(LocationProblem.DUPLICATE_COORDINATES) { catalog.save(null, "另一名稱", office) }
    }

    @Test fun unchangedEditIsAllowedButEditCannotCollideWithAnotherRecord() {
        val catalog = LocationCatalog().save(null, "公司", office).save(null, "住家", home)
        val id = catalog.locations.first().id
        assertEquals(catalog.locations, catalog.save(id, "公司", office).locations)
        expectProblem(LocationProblem.DUPLICATE_NAME) { catalog.save(id, "住家", office) }
        expectProblem(LocationProblem.DUPLICATE_COORDINATES) { catalog.save(id, "公司", home) }
    }

    @Test fun missingRecordCannotTurnAnUpdateIntoAnInsert() {
        expectProblem(LocationProblem.NOT_FOUND) { LocationCatalog().save("missing", "公司", office) }
    }

    @Test fun invalidAndNonFiniteCoordinatesAreRejected() {
        listOf(Coordinates(90.1, 0.0), Coordinates(-90.1, 0.0), Coordinates(0.0, 180.1),
            Coordinates(0.0, -180.1), Coordinates(Double.NaN, 0.0),
            Coordinates(0.0, Double.POSITIVE_INFINITY)).forEach {
            expectProblem(LocationProblem.INVALID_COORDINATES) { LocationCatalog().save(null, "測試", it) }
        }
        expectProblem(LocationProblem.EMPTY_NAME) { LocationCatalog().save(null, " \n ", office) }
        assertNull(Coordinates.parse("NaN", "120"))
        assertNull(Coordinates.parse("abc", "120"))
        assertNull(Coordinates.parse("", "120"))
        assertEquals(Coordinates(-90.0, 180.0), Coordinates.parse(" -90 ", "180"))
    }

    @Test fun oldRecordsArePreservedAndReceiveStableIds() {
        val json = """[{"name":"公司","lat":25.03,"lng":121.56},
            {"name":"公司","lat":25.03,"lng":121.56},
            {"name":"公司","lat":22.73,"lng":120.32}]"""
        val catalog = LocationCodec.decode(json)
        assertEquals(3, catalog.locations.size)
        assertEquals(3, catalog.locations.map { it.id }.toSet().size)
        assertEquals(catalog.locations, LocationCodec.decode(json).locations)
        assertEquals(catalog.locations, LocationCodec.decode(LocationCodec.encode(catalog)).locations)
    }

    @Test fun deduplicatePreservesFirstIdAndConflictingNamesOrCoordinates() {
        val records = listOf(SavedLocation("1", " Office ", office), SavedLocation("2", "office", office),
            SavedLocation("3", "office", home), SavedLocation("4", "Another name", office))
        val catalog = LocationCatalog(records)
        val cleaned = catalog.withoutExactDuplicates()
        assertEquals(listOf("1", "3", "4"), cleaned.locations.map { it.id })
        assertEquals(4, catalog.locations.size)
        assertEquals(cleaned.locations, cleaned.withoutExactDuplicates().locations)
    }

    @Test fun corruptStorageThrowsInsteadOfPretendingToBeAnEmptyCollection() {
        assertThrows(Exception::class.java) { LocationCodec.decode("broken-json") }
        assertThrows(Exception::class.java) { LocationCodec.decode("""[{"name":"missing coordinates"}]""") }
    }

    private fun expectProblem(problem: LocationProblem, edit: () -> Unit) {
        val error = assertThrows(LocationValidationException::class.java) { edit() }
        assertEquals(problem, error.problem)
    }
}
