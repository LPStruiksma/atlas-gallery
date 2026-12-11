package nl.atlas.gallery.featureorganization

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLocationConsentTest {
    @Test fun onlyFirstUngrantedPhotoCopyOffersConsent() {
        assertTrue(shouldOfferMediaLocation(AlbumTransferMode.COPY, true, false, false))
        assertFalse(shouldOfferMediaLocation(AlbumTransferMode.MOVE, true, false, false))
        assertFalse(shouldOfferMediaLocation(AlbumTransferMode.COPY, false, false, false))
        assertFalse(shouldOfferMediaLocation(AlbumTransferMode.COPY, true, true, false))
        assertFalse(shouldOfferMediaLocation(AlbumTransferMode.COPY, true, false, true))
    }
    @Test fun partialPhotoAccessNeverOffersConsentAndroidWouldRefuse() {
        assertFalse(shouldOfferMediaLocation(AlbumTransferMode.COPY, true, false, false, fullPhotoAccess = false))
        assertTrue(shouldOfferMediaLocation(AlbumTransferMode.COPY, true, false, false, fullPhotoAccess = true))
    }
    @Test fun retrySettingsOnlyAfterAnActualPriorRequestWithoutRationale() {
        assertFalse(shouldOpenMediaLocationSettings(false, false, false))
        assertFalse(shouldOpenMediaLocationSettings(true, true, false))
        assertFalse(shouldOpenMediaLocationSettings(true, false, true))
        assertTrue(shouldOpenMediaLocationSettings(true, false, false))
    }
}
