package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Jewel palette: profiles saved with the old pale colours keep their slot in the new one. */
class ProfileColorsTest {
    @Test fun oldColoursMoveToTheirSlotsNewColour() {
        val old = listOf(0xFFF3D9B1, 0xFFC98E6A, 0xFF8FA39A, 0xFFA6A2BD, 0xFFD3A66B).map { it.toInt() }
        assertEquals(Profiles.COLORS.toList(), old.map(Profiles::colorOf))
    }

    @Test fun newColoursStayAndUnknownOnesTakeTheFirst() {
        Profiles.COLORS.forEach { assertEquals(it, Profiles.colorOf(it)) }
        assertEquals(Profiles.COLORS[0], Profiles.colorOf(0xFF123456.toInt()))
    }

    @Test fun theJewelPaletteInOrder() {
        assertEquals(listOf(0xFFD2692B, 0xFF2E9A62, 0xFF3D76D6, 0xFF8B5FD1, 0xFFCE4C76).map { it.toInt() }, Profiles.COLORS.toList())
    }
}
