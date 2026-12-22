package app.maxus9.dash

import app.maxus9.dash.core.PlayAnswer
import app.maxus9.dash.core.RemoveAds
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoveAdsTest {
    @Test fun ownedUnlocks() {
        assertTrue(RemoveAds.saved(PlayAnswer.OWNED, false))
        assertTrue(RemoveAds.saved(PlayAnswer.OWNED, true))
    }

    @Test fun refundClears() = assertFalse(RemoveAds.saved(PlayAnswer.ABSENT, true))

    @Test fun errorKeepsTheSavedValue() {
        // Offline in the car or no Play on the box: a buyer stays ad-free.
        assertTrue(RemoveAds.saved(PlayAnswer.ERROR, true))
        assertFalse(RemoveAds.saved(PlayAnswer.ERROR, false))
    }

    @Test fun pendingDoesNotUnlock() = assertFalse(RemoveAds.saved(PlayAnswer.PENDING, false))
}
