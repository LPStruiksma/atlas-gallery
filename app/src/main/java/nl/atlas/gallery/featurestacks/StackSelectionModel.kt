package nl.atlas.gallery.featurestacks

/** A stack as consumed by selection and cover presentation. */
data class StackView(
    val stackId: String,
    val memberKeys: List<String>,
    val coverKey: String
) {
    constructor(stackId: String, stack: StackTile.Stack) : this(
        stackId,
        stack.memberIds.map { it.toString() },
        stack.coverId.toString()
    )
}

/** A candidate used to choose the best shot shown as a stack's cover. */
data class StackMember(
    val key: String,
    val qualityScore: Float?,
    val takenAtMillis: Long
)

/** Pure transformations for stack selection and presentation. */
object StackSelectionModel {
    /**
     * Expands selected cover keys to all members of their stacks. A selected
     * non-cover member, or a key that is not in a stack, remains selected by
     * itself.
     */
    fun expandSelection(selectedKeys: Set<String>, stacks: List<StackView>): Set<String> {
        if (selectedKeys.isEmpty()) return emptySet()

        val expanded = selectedKeys.toMutableSet()
        for (stack in stacks) {
            if (stack.coverKey in selectedKeys) expanded.addAll(stack.memberKeys)
        }
        return expanded
    }

    /**
     * Chooses the highest scored member. Missing or non-finite scores rank
     * below measured scores; equal or wholly absent scores prefer the earliest
     * shot, then key.
     */
    fun chooseCover(members: List<StackMember>): String {
        require(members.isNotEmpty()) { "A cover requires at least one member" }
        return members.minWith(
            compareByDescending<StackMember> { it.qualityScore?.takeIf(Float::isFinite) }
                .thenBy { it.takenAtMillis }
                .thenBy { it.key }
        ).key
    }

    /** Removes explicitly unstacked ids without disturbing stack order. */
    fun applyUnstacked(stacks: List<StackView>, unstackedIds: Set<String>): List<StackView> =
        stacks.filterNot { it.stackId in unstackedIds }
}
