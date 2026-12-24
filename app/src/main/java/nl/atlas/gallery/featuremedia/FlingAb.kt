package nl.atlas.gallery.featuremedia

/** Throwaway: which parts of #2323 run. 1 = loads ahead on a worker, 2 = lighter tile, 4 = how a thumbnail is made. */
internal object FlingAb {
    val mask = androidx.compose.runtime.mutableIntStateOf(7)
    fun has(bit: Int) = mask.intValue and bit != 0
    @Volatile var make = true
}
