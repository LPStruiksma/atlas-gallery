package nl.atlas.gallery.featurepeople.social

import org.junit.Assert.*
import org.junit.Test
import java.lang.ref.Reference
import kotlin.random.Random

class CoOccurrenceGraphTest {
    private val token = CoOccurrenceToken("grant-1", "model", "people-review:2")
    private fun row(media: String, person: String, time: Long? = 100L,
                    frame: Long? = null, revision: String = "source-revision-1",
                    provenance: CoOccurrenceProvenance = CoOccurrenceProvenance.MATCHED,
                    stamp: CoOccurrenceToken = token) =
        CoOccurrenceRow(stamp, person, media, revision,
            if (frame == null) CoOccurrenceMedia.PHOTO else CoOccurrenceMedia.VIDEO,
            time, frame, provenance)

    private fun graph(rows: List<CoOccurrenceRow>, stamp: CoOccurrenceToken = token) =
        CoOccurrenceGraph.build(CoOccurrenceSnapshot(stamp, rows))

    private fun <T> available(result: CoOccurrenceResult<T>): T {
        assertTrue("expected available: $result", result is CoOccurrenceResult.Available)
        return (result as CoOccurrenceResult.Available<T>).value
    }

    private fun pairs(g: CoOccurrenceGraph, person: String) = available(g.pairs(token, person))
    private fun exact(g: CoOccurrenceGraph, vararg people: String) =
        available(g.exact(token, people.toSet()))

    @Test fun directFramesAndProvenance() {
        val rows = listOf(row("p", "a"), row("p", "a", provenance = CoOccurrenceProvenance.CONFIRMED),
            row("p", "b"), row("v", "a", frame = 0), row("v", "b", frame = 1),
            row("v", "a", frame = 2), row("v", "b", frame = 2),
            row("q", "a"), row("q", "c"), row("r", "b"), row("r", "c"))
        val g = graph(rows.shuffled(Random(7)))
        val ab = pairs(g, "a").first()
        assertEquals("b", ab.personKey)
        assertEquals(2, ab.directCount)
        assertEquals(1, ab.photoCount)
        assertEquals(1, ab.frameCount)
        assertEquals(100L, ab.firstDirectMs)
        assertEquals(102L, ab.lastDirectMs)
        assertEquals(1, ab.sessionCount)
        assertEquals(listOf(CoOccurrenceMomentKey("p", null), CoOccurrenceMomentKey("v", 2)),
            exact(g, "a", "b").map { it.key })
        assertEquals(CoOccurrenceProvenance.CONFIRMED, exact(g, "a", "b").first().provenance["a"])
        assertTrue(exact(g, "a", "b", "c").isEmpty())
        assertTrue(exact(g).isEmpty())
        assertTrue(exact(g, "a", "unknown").isEmpty())
        assertTrue(pairs(g, "a").none { it.personKey == "a" })
        verify(rows, g)
    }

    @Test fun anchoredSessionsAndUndated() {
        val rows = listOf(row("a", "a", 1), row("b", "b", 600000),
            row("c", "a", 600001), row("d", "c", 600002),
            row("e", "b", 1200000), row("f", "b", 1200001),
            row("g", "c", 1200002), row("u", "a", null), row("u", "b", null),
            row("z", "a", 0), row("z", "c", 0),
            row("n", "a", -1), row("n", "c", -1),
            row("overflow", "a", Long.MAX_VALUE, 1),
            row("overflow", "c", Long.MAX_VALUE, 1))
        val g = graph(rows.shuffled(Random(8)))
        val ac = pairs(g, "a").single { it.personKey == "c" }
        assertEquals(3, ac.directCount)
        assertNull(ac.firstDirectMs)
        assertEquals(1, ac.sessionCount)
        assertEquals(600001L, ac.firstSessionMs)
        val ab = pairs(g, "a").single { it.personKey == "b" }
        assertEquals(2, ab.sessionCount)
        assertEquals(1L, ab.firstSessionMs)
        assertEquals(600001L, ab.lastSessionMs)
        verify(rows, g)
    }

    @Test fun rejectsInconsistentSnapshotsAndFencesReplacement() {
        val base = row("p", "a")
        val next = token.copy(publicationGeneration = "people-review:3")
        val malformed = listOf(
            listOf(base, row("p", "b", revision = "source-revision-2")),
            listOf(base, row("p", "b", stamp = next)),
            listOf(base, row("p", "b", time = 101)),
            listOf(base, row("p", "b", frame = 0)),
            listOf(base.copy(media = CoOccurrenceMedia.VIDEO)),
            listOf(base.copy(frameMs = 0)),
            listOf(row("v", "b", frame = -1))
        )
        malformed.forEach { rows ->
            try { graph(rows); fail("accepted inconsistent snapshot") }
            catch (_: IllegalArgumentException) { }
        }
        val original = graph(listOf(base, row("p", "b")))
        assertEquals("REVIEW_GENERATION", (original.pairs(next, "a") as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("REVIEW_GENERATION", (original.exact(next, setOf("a")) as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("AUTHORIZATION_EPOCH", (original.exact(token.copy(authorizationEpoch = "grant-2"), emptySet()) as CoOccurrenceResult.Unavailable).failure.code)
        assertEquals("MODEL_VERSION", (original.pairs(token.copy(modelVersion = "other"), "a") as CoOccurrenceResult.Unavailable).failure.code)
        // Display names are not inputs; renaming cannot change stable-key evidence.
        val displayNames = mutableMapOf("a" to "Old name")
        displayNames["a"] = "New name"
        assertEquals(1, exact(original, "a", "b").size)
        val replacement = graph(listOf(base.copy(token = next, revision = "source-revision-2"),
            row("p", "split", revision = "source-revision-2", stamp = next)), next)
        assertTrue(available(replacement.exact(next, setOf("a", "b"))).isEmpty())
        assertEquals(1, available(replacement.exact(next, setOf("a", "split"))).size)
        assertEquals("REVIEW_GENERATION", (replacement.pairs(token, "a") as CoOccurrenceResult.Unavailable).failure.code)
    }

    private data class RefMoment(val key: CoOccurrenceMomentKey, val date: Long?, val people: Set<String>)
    private data class RefPair(var photos: Int = 0, var frames: Int = 0, var sessions: Int = 0,
        var first: Long? = null, var last: Long? = null, var firstSession: Long? = null, var lastSession: Long? = null)
    private fun refMoments(rows: List<CoOccurrenceRow>) = rows.groupBy { CoOccurrenceMomentKey(it.mediaKey, it.frameMs) }
        .map { (key, members) ->
            val t = members.first().captureMs
            val offset = key.frameMs ?: 0
            RefMoment(key, if (t != null && t > 0 && t <= Long.MAX_VALUE - offset) t + offset else null,
                members.map { it.personKey }.toSet())
        }

    private fun oracle(moments: List<RefMoment>): Map<Pair<String,String>, RefPair> {
        val result = mutableMapOf<Pair<String,String>, RefPair>()
        fun eachPair(people: Set<String>, action: (RefPair) -> Unit) {
            for (a in people) for (b in people) if (a < b) action(result.getOrPut(a to b) { RefPair() })
        }
        for (m in moments) eachPair(m.people) { p ->
            if (m.key.frameMs == null) p.photos++ else p.frames++
            m.date?.let { d -> p.first = minOf(p.first ?: d, d); p.last = maxOf(p.last ?: d, d) }
        }
        val dated = moments.filter { it.date != null }.sortedBy { it.date }
        var start = 0
        while (start < dated.size) {
            val anchor = dated[start].date!!
            val people = mutableSetOf<String>()
            var end = start
            while (end < dated.size && dated[end].date!! - anchor < 600000L) {
                people.addAll(dated[end].people)
                end++
            }
            eachPair(people) { p ->
                p.sessions++
                if (p.firstSession == null) p.firstSession = anchor
                p.lastSession = anchor
            }
            start = end
        }
        return result
    }

    private fun compare(moments: List<RefMoment>, g: CoOccurrenceGraph, selections: List<Set<String>>) {
        val expected = oracle(moments)
        val people = moments.flatMap { it.people }.toSet()
        for (a in people) {
            val want = expected.mapNotNull { (key, p) ->
                val b = when (a) { key.first -> key.second; key.second -> key.first; else -> return@mapNotNull null }
                CoOccurrencePair(b, p.photos, p.frames, p.sessions, p.first, p.last, p.firstSession, p.lastSession)
            }.sortedWith(compareByDescending<CoOccurrencePair> { it.directCount }
                .thenByDescending { it.sessionCount }.thenBy { it.personKey })
            assertEquals("pairs for $a", want, pairs(g, a))
        }
        for (selection in selections) {
            val want = if (selection.isEmpty()) emptyList() else moments.filter { it.people.containsAll(selection) }
                .map { it.key }.sortedWith(compareBy<CoOccurrenceMomentKey> { it.mediaKey }.thenBy { it.frameMs })
            assertEquals("intersection $selection", want, available(g.exact(token, selection)).map { it.key })
        }
    }

    private fun verify(rows: List<CoOccurrenceRow>, g: CoOccurrenceGraph) =
        compare(refMoments(rows), g, listOf(emptySet(), setOf("a"), setOf("a","b"), setOf("a","b","c"), setOf("unknown")))

    @Test fun randomizedIndependentOracle() {
        repeat(15) { seed ->
            val random = Random(seed)
            val rows = mutableListOf<CoOccurrenceRow>()
            repeat(80) { i ->
                val time = if (i % 7 == 0) null else random.nextLong(1, 4_000_000)
                repeat(if (i % 3 == 0) 4 else 1) { frame ->
                    repeat(random.nextInt(1, 5)) {
                        rows += row("m$i", listOf("a","b","c","d","e")[random.nextInt(5)], time,
                            if (i % 3 == 0) frame.toLong() else null)
                    }
                }
            }
            verify(rows, graph(rows.shuffled(random)))
        }
    }

    @Test fun syntheticScaleOracleAndRetainedHeap() {
        val rows = ArrayList<CoOccurrenceRow>()
        val moments = ArrayList<RefMoment>()
        val keys = List(60) { "person-${100 + it}" }
        fun add(media: String, frame: Long?, date: Long, members: Set<String>, duplicate: Boolean) {
            moments += RefMoment(CoOccurrenceMomentKey(media, frame), date + (frame ?: 0), members)
            for (p in members) rows += row(media, p, date, frame)
            if (duplicate) rows += row(media, members.first(), date, frame, provenance = CoOccurrenceProvenance.CONFIRMED)
        }
        repeat(250_000) { i ->
            val n = if (i % 5 == 0) 6 else if (i % 3 == 0) 2 else 1
            val members = (0 until n).map { keys[(i * 13 + it * 7) % 60] }.toSet()
            add("photo-${1_000_000 + i}", null, 1L + (i / 5) * 600000L + i % 5 * 1000L, members, i % 31 == 0)
        }
        repeat(1000) { i ->
            repeat(10) { frame ->
                add("video-${1000+i}", frame * 1000L, 31_000_000_001L + i * 600000L,
                    setOf(keys[(i+frame)%60], keys[(i+frame+17)%60]), frame == 0)
            }
        }
        val snapshot = CoOccurrenceSnapshot(token, rows)
        fun used(): Long {
            repeat(3) { System.gc(); Thread.sleep(30) }
            val runtime = Runtime.getRuntime()
            return runtime.totalMemory() - runtime.freeMemory()
        }
        // This thread's own work: what runs beside it, in another test process too, does not count.
        val clock = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val read = Class.forName("java.lang.management.ThreadMXBean").getMethod("getCurrentThreadCpuTime")
        fun cpuNanos() = read.invoke(clock) as Long
        // Warmup and reference computation are excluded from measured builds.
        compare(moments, CoOccurrenceGraph.build(snapshot), listOf(setOf(keys[0]), setOf(keys[0],keys[7]), setOf(keys[0],keys[7],keys[14]), setOf("unknown")))
        val times = mutableListOf<Long>()
        val deltas = mutableListOf<Long>()
        repeat(3) {
            val before = used()
            val start = cpuNanos()
            val g = CoOccurrenceGraph.build(snapshot)
            times += cpuNanos() - start
            deltas += used() - before
            Reference.reachabilityFence(g)
            Reference.reachabilityFence(snapshot)
        }
        Reference.reachabilityFence(moments)
        println("CoOccurrence scale: JVM=${System.getProperty("java.vm.name")} ${System.getProperty("java.version")}; os=${System.getProperty("os.name")} ${System.getProperty("os.arch")}; CPUs=${Runtime.getRuntime().availableProcessors()}; maxHeap=${Runtime.getRuntime().maxMemory()}; buildNs=$times; retainedDeltaBytes=$deltas; medianNs=${times.sorted()[1]}; medianBytes=${deltas.sorted()[1]}; GC/noise caveat: incremental retained used-heap delta, not peak or device measurement")
        assertTrue("median build ns $times", times.sorted()[1] < 2_000_000_000L)
        assertTrue("median retained bytes $deltas", deltas.sorted()[1] < 40L * 1024 * 1024)
    }
}
