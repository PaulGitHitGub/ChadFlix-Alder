package dev.alder

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardSystemTest {
    @Test
    fun zeroSaturationUsesAndroidLuminanceAndPreservesAlpha() {
        assertEquals(0xff363636.toInt(), greyPixel(0xffff0000.toInt()))
        assertEquals(0xffb6b6b6.toInt(), greyPixel(0xff00ff00.toInt()))
        assertEquals(0xff121212.toInt(), greyPixel(0xff0000ff.toInt()))
        assertEquals(0x7f606060, greyPixel(0x7f407020))
        assertEquals(0, greyPixel(0))
        assertEquals(-1, greyPixel(-1))
    }

    @Test
    fun changingAMarkRejectsLateArtAndLogoLoadsInBothDirections() {
        fun tags(label: String?) = cardLook(label).let {
            listOf(ImageVariant("poster", 228, it.picture), ImageVariant("art", 662, it.picture), ImageVariant("logo", 331, it.logo))
        }
        val colour = tags(null)
        val watched = tags("Watched")
        assertNull(colour.first().look)
        assertEquals("grey", watched.first().look?.name)
        assertFalse(colour.last().look?.name == watched.last().look?.name)
        assertEquals("art", watched[1].url)
        assertEquals(watched, tags("In Cinemas"))
        assertTrue(colour.none { it in watched })
        assertTrue(watched.none { it in tags(null) })
        assertEquals(colour, tags(null))
    }

    @Test
    fun lateResultsCannotReplaceTheCurrentLookOrAnUnloadedImage() {
        val colour = ImageVariant("art", 662, null)
        val grey = colour.copy(look = cardLook("Watched").picture)
        var deliveries = 0
        ifCurrentImage(grey, colour) { deliveries++ }
        ifCurrentImage(colour, grey) { deliveries++ }
        ifCurrentImage(null, grey) { deliveries++ }
        assertEquals(0, deliveries)
        ifCurrentImage(grey.copy(), grey) { deliveries++ }
        assertEquals(1, deliveries)
    }

    @Test
    fun cardReleaseUsesTheRemoteHoldDuration() {
        val ok = KeyEvent.KEYCODE_DPAD_CENTER
        assertFalse(heldCardConfirm(ok, KeyEvent.ACTION_UP, 399, 400))
        assertTrue(heldCardConfirm(ok, KeyEvent.ACTION_UP, 400, 400))
        assertTrue(heldCardConfirm(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_UP, 1000, 400))
        assertTrue(heldCardConfirm(KeyEvent.KEYCODE_SPACE, KeyEvent.ACTION_UP, 400, 400))
        assertTrue(heldCardConfirm(KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.ACTION_UP, 400, 400))
        assertFalse(heldCardConfirm(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_UP, 400, 400))
        assertFalse(heldCardConfirm(ok, KeyEvent.ACTION_DOWN, 1000, 400))
        assertFalse(heldCardConfirm(ok, KeyEvent.ACTION_DOWN, 399, 400, repeatCount = 1))
        assertTrue(heldCardConfirm(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_DOWN, 400, 400, repeatCount = 1))
        assertTrue(heldCardConfirm(ok, KeyEvent.ACTION_DOWN, 1900, 400, repeatCount = 2))
        assertFalse(heldCardConfirm(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, 1000, 400))
    }

    @Test
    fun backdropSubstitutesKeepTheirTitleWhilePostersAndChannelLogosStayClean() {
        assertTrue(cardNeedsTitle(live = false, wide = false, loadedUrl = null, posterUrl = "poster"))
        assertFalse(cardNeedsTitle(live = false, wide = false, loadedUrl = "poster", posterUrl = "poster"))
        assertTrue(cardNeedsTitle(live = false, wide = false, loadedUrl = "backdrop", posterUrl = "poster"))
        assertTrue(cardNeedsTitle(live = false, wide = false, loadedUrl = "backdrop", posterUrl = null))
        assertTrue(cardNeedsTitle(live = false, wide = true, loadedUrl = "backdrop", posterUrl = "poster"))
        assertFalse(cardNeedsTitle(live = true, wide = true, loadedUrl = "logo", posterUrl = "logo"))
        assertTrue(cardNeedsTitle(live = true, wide = true, loadedUrl = null, posterUrl = null))
    }

    @Test
    fun pickCardImageUrlAndMetaRequestsFollowCardType() {
        // Portrait poster prefers posterUrl, falls back to artUrl, requests meta only when both are missing.
        assertEquals("p.jpg", pickCardImageUrl(live = false, wide = false, settled = false, posterUrl = "p.jpg", artUrl = "a.jpg"))
        assertEquals("a.jpg", pickCardImageUrl(live = false, wide = false, settled = false, posterUrl = null, artUrl = "a.jpg"))
        assertNull(pickCardImageUrl(live = false, wide = false, settled = false, posterUrl = null, artUrl = null))
        assertFalse(needsCardMeta(live = false, wide = false, posterUrl = "p.jpg", artUrl = null))
        assertTrue(needsCardMeta(live = false, wide = false, posterUrl = null, artUrl = null))

        // Wide non-live card waits for art when unsettled, then falls back to poster once settled.
        assertNull(pickCardImageUrl(live = false, wide = true, settled = false, posterUrl = "p.jpg", artUrl = null))
        assertEquals("p.jpg", pickCardImageUrl(live = false, wide = true, settled = true, posterUrl = "p.jpg", artUrl = null))
        assertEquals("a.jpg", pickCardImageUrl(live = false, wide = true, settled = false, posterUrl = "p.jpg", artUrl = "a.jpg"))
        assertTrue(needsCardMeta(live = false, wide = true, posterUrl = "p.jpg", artUrl = null))
        assertFalse(needsCardMeta(live = false, wide = true, posterUrl = "p.jpg", artUrl = "a.jpg"))

        // Live card prefers posterUrl immediately without waiting for settled.
        assertEquals("logo.png", pickCardImageUrl(live = true, wide = true, settled = false, posterUrl = "logo.png", artUrl = "bg.jpg"))
        assertEquals("bg.jpg", pickCardImageUrl(live = true, wide = true, settled = false, posterUrl = null, artUrl = "bg.jpg"))
        assertFalse(needsCardMeta(live = true, wide = true, posterUrl = "logo.png", artUrl = null))
    }

    @Test
    fun isLogoImageDetectsTransparencyAndAspectMismatch() {
        // Opaque bitmap matching card aspect ratio fills the card via CENTER_CROP.
        assertFalse(isLogoImage(hasAlpha = false, bitmapWidth = 200, bitmapHeight = 112, cardWidthPx = 200, cardHeightPx = 112))
        assertFalse(isLogoImage(hasAlpha = false, bitmapWidth = 100, bitmapHeight = 150, cardWidthPx = 88, cardHeightPx = 132))

        // Transparent bitmap or mismatched aspect ratio sits centered on glass.
        assertTrue(isLogoImage(hasAlpha = true, bitmapWidth = 200, bitmapHeight = 112, cardWidthPx = 200, cardHeightPx = 112))
        assertTrue(isLogoImage(hasAlpha = false, bitmapWidth = 128, bitmapHeight = 128, cardWidthPx = 200, cardHeightPx = 112))
        assertTrue(isLogoImage(hasAlpha = false, bitmapWidth = 200, bitmapHeight = 100, cardWidthPx = 88, cardHeightPx = 132))
    }

    @Test
    fun railTargetScrollSlidesToStartAndClampsAtRightMargin() {
        val step = 104
        val stripWidth = 10 * step + 96
        val scrollerWidth = 700
        assertEquals(0, railTargetScroll(index = 0, stepPx = step, stripWidthPx = stripWidth, scrollerWidthPx = scrollerWidth))
        assertEquals(312, railTargetScroll(index = 3, stepPx = step, stripWidthPx = stripWidth, scrollerWidthPx = scrollerWidth))
        assertEquals(stripWidth - scrollerWidth, railTargetScroll(index = 9, stepPx = step, stripWidthPx = stripWidth, scrollerWidthPx = scrollerWidth))
        assertEquals(0, railTargetScroll(index = 2, stepPx = step, stripWidthPx = 400, scrollerWidthPx = scrollerWidth))
    }

    @Test
    fun isCardVisibleInRailCullsLeftMarginSliversAndKeepsFocusedCard() {
        val pad = 48
        val width = 900
        // Card whose right edge slid into or past the left margin is hidden unless focused.
        assertFalse(isCardVisibleInRail(isFocused = false, cardLeftPx = 0, cardRightPx = 88, scrollXPx = 50, scrollerWidthPx = width, paddingStartPx = pad, cullLeft = true))
        assertTrue(isCardVisibleInRail(isFocused = true, cardLeftPx = 0, cardRightPx = 88, scrollXPx = 50, scrollerWidthPx = width, paddingStartPx = pad, cullLeft = true))

        // Card inside the viewport is visible; card past the right edge is hidden.
        assertTrue(isCardVisibleInRail(isFocused = false, cardLeftPx = 152, cardRightPx = 240, scrollXPx = 104, scrollerWidthPx = width, paddingStartPx = pad, cullLeft = true))
        assertFalse(isCardVisibleInRail(isFocused = false, cardLeftPx = 1010, cardRightPx = 1098, scrollXPx = 104, scrollerWidthPx = width, paddingStartPx = pad, cullLeft = true))

        // When cullLeft is false (Details overlay), cards remain visible regardless of scroll position.
        assertTrue(isCardVisibleInRail(isFocused = false, cardLeftPx = 0, cardRightPx = 88, scrollXPx = 50, scrollerWidthPx = width, paddingStartPx = pad, cullLeft = false))
    }

    @Test
    fun cardBadgeLabelShowsNewEpisodesOnContinueWatchingRowPosters() {
        // Continue Watching cards pass grid = false, wide = false, and must still render +N badges.
        assertEquals("+2", cardBadgeLabel(newEpisodes = 2))
        assertNull(cardBadgeLabel(newEpisodes = 0)) // a watched film's tick is gone: its card says "Watched" instead
    }
}
