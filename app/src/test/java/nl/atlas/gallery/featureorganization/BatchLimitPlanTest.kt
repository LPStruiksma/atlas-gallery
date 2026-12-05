package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.*
import org.junit.Test

/** LIMIT-1 rev 3: total selection is not a MediaStore round or Share payload. */
class BatchLimitPlanTest {
    private val offered = BatchSelectionAction.entries.toSet()
    private val mutations = setOf(BatchSelectionAction.TRASH,
        BatchSelectionAction.FAVORITE, BatchSelectionAction.COPY, BatchSelectionAction.MOVE)

    @Test fun nonShareActionsRemainReachableAcrossOldCapsAndRoundBoundaries() {
        for (count in listOf(1, 200, 201, 500, 501, 2000, 2001, 5400, 150000)) {
            val plan = planBatchSelection(
                BatchSelectionUiState(count, count, sourceCurrent = true), offered)
            assertTrue("count=$count", plan.actions.containsAll(mutations))
            assertTrue("count=$count", plan.presentedActions.containsAll(mutations))
            assertEquals(count <= MAX_BATCH_SHARE_ITEMS, BatchSelectionAction.SHARE in plan.actions)
        }
    }

    @Test fun emptyStaleAndBusySelectionsNeverEnableMutations() {
        for (state in listOf(
            BatchSelectionUiState(0, 150000, sourceCurrent = true),
            BatchSelectionUiState(5400, 150000, sourceCurrent = false),
            BatchSelectionUiState(5400, 150000, sourceCurrent = true, isOperating = true)
        )) {
            assertTrue(planBatchSelection(state, offered).actions.isEmpty())
        }
    }

    @Test fun transferEligibilityIsIndependentOfShareCountButStillRequiresAccess() {
        val records = (1L..5400L).map { id ->
            MediaRecord(id, "content://media/external_primary/images/media/$id",
                "p$id.jpg", "Pictures/Synthetic/", 10L, id, false)
        }
        val selection = GalleryBatchSelection.of(records, 1L, records.map { it.uri }.toSet())!!
        assertEquals(BatchTransferGate.PROCEED,
            gateBatchTransfer(selection, false, true, true))
        assertEquals(BatchTransferGate.ACCESS_CHANGED,
            gateBatchTransfer(selection, false, false, true))
        assertEquals(BatchTransferGate.IGNORE,
            gateBatchTransfer(selection, true, true, true))
    }
}
