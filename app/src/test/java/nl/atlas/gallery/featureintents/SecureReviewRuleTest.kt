package nl.atlas.gallery.featureintents

import org.junit.Assert.assertEquals
import org.junit.Test

class SecureReviewRuleTest {
    private val now = 1_800_000_000L

    private fun decide(age: Long, trashed: Boolean = false) =
        SecureReviewRule.decide(SecureReviewItem.Row(now - age, trashed), now)

    @Test fun fresh() = assertEquals(SecureReviewDecision.FRESH, decide(0))
    @Test fun exactlyTenMinutes() = assertEquals(SecureReviewDecision.FRESH, decide(600))
    @Test fun older() = assertEquals(SecureReviewDecision.TOO_OLD, decide(601))
    @Test fun future() = assertEquals(SecureReviewDecision.FUTURE, decide(-1))
    @Test fun trashed() = assertEquals(SecureReviewDecision.TRASHED, decide(1, trashed = true))

    @Test fun noRow() = assertEquals(SecureReviewDecision.NO_ROW,
        SecureReviewRule.decide(SecureReviewItem.NoRow, now))

    @Test fun unreadable() = assertEquals(SecureReviewDecision.UNREADABLE,
        SecureReviewRule.decide(SecureReviewItem.Unreadable, now))

    @Test fun notMediaStore() = assertEquals(SecureReviewDecision.NOT_MEDIA_STORE,
        SecureReviewRule.decide(SecureReviewItem.NotMediaStore, now))
}
