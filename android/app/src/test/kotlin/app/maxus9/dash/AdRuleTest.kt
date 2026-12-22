package app.maxus9.dash

import app.maxus9.dash.core.AdMode
import app.maxus9.dash.core.AdRule
import org.junit.Assert.assertEquals
import org.junit.Test

class AdRuleTest {
    private fun mode(reading: Boolean = true, onDrive: Boolean = false, moving: Boolean? = null,
                     still: Long = 0, blocked: Boolean = false, removed: Boolean = false, short: Boolean = false,
                     low: Boolean = false) =
        AdRule.mode(reading, onDrive, moving, still, blocked, removed, short, low)

    @Test fun stopShowsLarge() {
        assertEquals(AdMode.LARGE, mode(reading = false))
        assertEquals(AdMode.LARGE, mode(reading = false, onDrive = true, moving = true))
    }

    @Test fun movingIsSmallAndNoneOnDrive() {
        assertEquals(AdMode.SMALL, mode(moving = true))
        assertEquals(AdMode.NONE, mode(moving = true, onDrive = true))
    }

    @Test fun largeOnlyAfterTenSecondsStill() {
        assertEquals(AdMode.SMALL, mode(moving = false, still = 9_999))
        assertEquals(AdMode.NONE, mode(moving = false, still = 9_999, onDrive = true))
        assertEquals(AdMode.LARGE, mode(moving = false, still = 10_000))
        assertEquals(AdMode.LARGE, mode(moving = false, still = 60_000, onDrive = true))
    }

    @Test fun unknownMotionWithoutAnOfflineHeaderStillCountsAsMoving() {
        assertEquals(AdMode.SMALL, mode(moving = null, still = 60_000))
        assertEquals(AdMode.NONE, mode(moving = null, onDrive = true))
    }

    @Test fun disconnectedDriveUsesOnlyAnAvailableLandscapeHeader() {
        fun drive(header: Boolean? = true, offline: Boolean = true, moving: Boolean? = null,
                  blocked: Boolean = false, removed: Boolean = false) =
            AdRule.mode(true, true, moving, 0, blocked, removed, headerFits = header, disconnected = offline)
        assertEquals(AdMode.SMALL, drive())
        assertEquals(AdMode.NONE, drive(header = null))
        assertEquals(AdMode.NONE, drive(header = false))
        assertEquals(AdMode.NONE, drive(offline = false))
        assertEquals(AdMode.NONE, drive(moving = true))
        assertEquals(AdMode.NONE, drive(blocked = true))
        assertEquals(AdMode.NONE, drive(removed = true))
    }

    @Test fun confirmationOrKitRunHidesAll() {
        assertEquals(AdMode.NONE, mode(blocked = true, reading = false))
        assertEquals(AdMode.NONE, mode(blocked = true, moving = false, still = 60_000))
    }

    @Test fun shortScreenHidesAll() {
        assertEquals(AdMode.NONE, mode(short = true, reading = false))
        assertEquals(AdMode.NONE, mode(short = true, moving = false, still = 60_000))
        assertEquals(AdMode.NONE, mode(short = true, moving = true))
    }

    @Test fun lowScreenGetsOnlyTheSmallBanner() {
        // The car box (480 dp): parked shows the small banner, moving rules stay the same.
        assertEquals(AdMode.SMALL, mode(low = true, reading = false))
        assertEquals(AdMode.SMALL, mode(low = true, moving = false, still = 60_000))
        assertEquals(AdMode.SMALL, mode(low = true, moving = true))
        assertEquals(AdMode.NONE, mode(low = true, moving = true, onDrive = true))
        assertEquals(AdMode.SMALL, mode(low = true, reading = false, onDrive = true))
    }

    @Test fun landscapeUsesOnlyAFittingHeaderRegardlessOfHeight() {
        fun header(fits: Boolean = true, drive: Boolean = false, reading: Boolean = true,
                   moving: Boolean? = null, still: Long = 0, short: Boolean = true,
                   removed: Boolean = false, blocked: Boolean = false) =
            AdRule.mode(reading, drive, moving, still, blocked, removed, short, headerFits = fits)
        assertEquals(AdMode.SMALL, header())
        assertEquals(AdMode.SMALL, header(moving = true))
        assertEquals(AdMode.SMALL, header(drive = true, reading = false))
        assertEquals(AdMode.SMALL, header(drive = true, moving = false, still = 10_000, short = false))
        assertEquals(AdMode.NONE, header(drive = true, moving = true))
        assertEquals(AdMode.NONE, header(drive = true))
        assertEquals(AdMode.NONE, header(drive = true, moving = false, still = 9_999))
        assertEquals(AdMode.NONE, header(fits = false, short = false, reading = false))
        assertEquals(AdMode.NONE, header(removed = true))
        assertEquals(AdMode.NONE, header(blocked = true, reading = false))
    }

    @Test fun removedHidesAllEverywhere() {
        assertEquals(AdMode.NONE, mode(removed = true, reading = false))
        assertEquals(AdMode.NONE, mode(removed = true, moving = false, still = 60_000))
        assertEquals(AdMode.NONE, mode(removed = true, moving = true))
        assertEquals(AdMode.NONE, mode(removed = true, moving = true, onDrive = true))
    }
}
