package nl.atlas.gallery.featurepersistence

import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeopleHomeHiddenQueryTest {
    @Test fun hiddenCoverAndCountsFollowVisibilityWithoutReindexing() {
        val epoch = "visible"
        val keys = (1..9).map {
            if (it == 5) "content://synthetic/primary/video/5#video"
            else "content://synthetic/primary/image/$it#photo"
        }
        FaceIndexStore(RuntimeEnvironment.getApplication()).use { store ->
            store.beginSnapshot(epoch)
            store.stageBatch(epoch, keys.map { IndexedMedia(it, "generation:1") })
            store.commitSnapshot(epoch, "detector-1")
            val box = IndexedFaceBox(0.1f, 0.2f, 0.5f, 0.8f)
            while (true) {
                val lease = store.claim(epoch) ?: break
                val axis = if (lease.media.key in keys.take(5)) 0 else 1
                val vector = FloatArray(SFaceModel.DIMENSION) { if (it == axis) 1f else 0f }
                assertTrue(store.completeEmbeddings(lease, listOf(box), listOf(vector),
                    SFaceModel.EMBEDDER_VERSION, frameMs = if (lease.media.key == keys[4])
                        listOf(1000L) else emptyList()))
            }
            assertTrue(store.materializeClusters(epoch))
            fun home(hidden: Set<String> = emptySet()) = requireNotNull(store.peopleHome(epoch, hidden))
            fun media(uid: String) = store.faceMedia(epoch, listOf(uid)).getValue(uid).key
            val groups = home().unnamed
            assertEquals(listOf(5, 4), groups.map { it.faceCount })
            val anchor = media(groups.first().anchorUid)
            val others = keys.take(5) - anchor
            assertEquals(listOf(4, 3), home(others.take(2).toSet()).unnamed.map { it.faceCount })
            assertEquals(groups.drop(1), home(others.take(3).toSet()).unnamed)
            assertEquals(groups.drop(1), home(setOf(anchor)).unnamed)

            val prior = requireNotNull(store.peopleReview(epoch))
            val group = prior.clusters.unknownClusters.single { it.members.size == 5 }
            val person = PersonKey("ada")
            val named = requireNotNull(reviewPeopleCluster(
                PeopleClusterReviewState(epoch, prior.generation, prior.clusters, prior.names),
                PeopleReviewAction.NameCluster(group.id, person, "Ada")))
            assertNotNull(store.commitPeopleReview(epoch, prior.generation, named.clusters, named.names))
            val automatic = home().people.getValue(person).coverFaceUid
            assertNotEquals(automatic, home(setOf(media(automatic))).people.getValue(person).coverFaceUid)
            val chosen = named.clusters.reviews.confirmed.keys.first {
                it.localHex != automatic && media(it.localHex) != keys[4]
            }.localHex
            assertTrue(store.setPersonCoverOverride(epoch, person, chosen))
            val before = home()
            assertEquals(chosen, before.people.getValue(person).coverFaceUid)
            assertEquals(5, before.people.getValue(person).mediaCount)
            val hidden = (1..1000).mapTo(linkedSetOf()) { "other/$it" } + media(chosen)
            fun verify() {
                val visible = home(hidden).people.getValue(person)
                assertEquals(4, visible.faceCount)
                assertEquals(4, visible.mediaCount)
                assertEquals(3, visible.photoCount)
                assertEquals(1, visible.videoCount)
                assertEquals(0, home(hidden + keys[4]).people.getValue(person).videoCount)
                assertNotEquals(chosen, visible.coverFaceUid)
                assertFalse(home(keys.take(5).toSet()).people.containsKey(person))
                assertNull(store.peopleHome("stale", hidden))
                assertEquals(before, home())
            }
            verify()
            store.writableDatabase.execSQL("UPDATE people_home_generation SET revision=NULL")
            verify()
        }
    }
}
