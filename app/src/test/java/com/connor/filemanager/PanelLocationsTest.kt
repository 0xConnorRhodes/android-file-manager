package com.connor.filemanager

import com.connor.filemanager.data.restoredLocations
import com.connor.filemanager.fs.Location
import org.junit.Assert.assertEquals
import org.junit.Test

class PanelLocationsTest {
    @Test
    fun restoresSavedLocationsPerPanel() {
        val saved = listOf(Location("s1", "/srv"), Location("local", "/sdcard"))
        assertEquals(saved, restoredLocations(saved, setOf("s1")))
    }

    @Test
    fun dropsLocationsForDeletedConnections() {
        val saved = listOf(Location("gone", "/x"), Location("s1", "/y"))
        assertEquals(
            listOf(Location(Location.LOCAL_ID, "/"), Location("s1", "/y")),
            restoredLocations(saved, setOf("s1")),
        )
    }

    @Test
    fun emptySavedFallsBackToLocalRoots() {
        assertEquals(
            listOf(Location(Location.LOCAL_ID, "/"), Location(Location.LOCAL_ID, "/")),
            restoredLocations(emptyList(), emptySet()),
        )
    }
}
