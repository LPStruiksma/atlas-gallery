package nl.atlas.gallery

import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.groups.PersonGroupsEdit
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonPageFacts
import nl.atlas.gallery.featurepersistence.PeopleUndoToken

/**
 * PERSON-FEEDBACK (#1649): what one committed person-page write changed, in
 * the words of its message line. [done] is shown only after the store
 * accepted the write; [undone] only after its exact Undo was accepted.
 */
internal sealed interface PersonPageChange {
    val done: String
    val undone: String

    /** Remove from this person; [from] is null for an unnamed group. */
    data class Removed(val photos: Int, val videos: Int, val from: String?) : PersonPageChange {
        private val what get() = personItems(photos, videos)
        override val done get() = "Removed $what from ${from ?: "this group"}"
        override val undone get() = "$what ${if (photos + videos == 1) "is" else "are"} back in " +
            (from ?: "this group")
    }
    data class Hidden(val name: String) : PersonPageChange {
        override val done get() = "$name is hidden"
        override val undone get() = "$name is shown again"
    }
    data class Shown(val name: String) : PersonPageChange {
        override val done get() = "$name is shown"
        override val undone get() = "$name is hidden again"
    }
    /** YEARS-1 (#586). [hidden]: they are also hidden, and stay so when they are no longer ignored. */
    data class Ignored(val name: String, val hidden: Boolean) : PersonPageChange {
        override val done get() = "$name is ignored"
        override val undone get() = noLongerIgnored(name, hidden)
    }
    data class NoLongerIgnored(val name: String, val hidden: Boolean) : PersonPageChange {
        override val done get() = noLongerIgnored(name, hidden)
        override val undone get() = "$name is ignored again"
    }
    /** A first name for an unnamed group. */
    data class Named(val name: String) : PersonPageChange {
        override val done get() = "Named $name"
        override val undone get() = "No longer named $name"
    }
    data class Renamed(val name: String, val previous: String) : PersonPageChange {
        override val done get() = "Renamed to $name"
        override val undone get() = "Renamed back to $previous"
    }
    /** Merge with… or a typed name that belongs to someone else (confirmed first). */
    data class Merged(val into: String, val group: Boolean) : PersonPageChange {
        override val done get() = if (group) "Added to $into" else "Merged into $into"
        // Offered only when it takes back a part of a split (PeopleUndoJournal.capture, #233).
        override val undone get() = if (group) "No longer added to $into" else "No longer merged into $into"
    }
}

private fun noLongerIgnored(name: String, hidden: Boolean) =
    if (hidden) "$name is no longer ignored, but still hidden" else "$name is back in People"

/** "2 photos", "1 video", "3 items" when photos and videos are mixed. */
internal fun personItems(photos: Int, videos: Int): String =
    nl.atlas.gallery.featurepeopleui.personPageCount(photos, videos)

/**
 * The message for a Remove: only the chosen photos that hold one of the
 * person's own faces leave the person, so only those are counted.
 */
internal fun removedChange(
    facts: PersonPageFacts,
    facesByUri: Map<String, Set<NativeFaceObservationId>>,
    shown: List<MediaRecord>,
    chosen: Set<String>
): PersonPageChange.Removed {
    val own = facts.faces.toHashSet()
    val leaving = chosen.filterTo(HashSet()) { uri -> facesByUri[uri].orEmpty().any { it in own } }
    val videos = shown.count { it.uri in leaving && it.isVideo }
    return PersonPageChange.Removed(leaving.size - videos, videos, facts.name)
}

/** The change a committed person-page [action] made, from the page's facts before it. */
internal fun personPageChange(before: PersonPageFacts?, action: PeopleReviewAction,
                              intoName: String? = null): PersonPageChange? = when (action) {
    is PeopleReviewAction.SetPersonHidden -> before?.name?.let {
        if (action.hidden) PersonPageChange.Hidden(it) else PersonPageChange.Shown(it)
    }
    is PeopleReviewAction.NameCluster -> PersonPageChange.Named(action.name)
    is PeopleReviewAction.RenamePerson -> before?.name?.let { PersonPageChange.Renamed(action.name, it) }
    is PeopleReviewAction.MergePeople -> intoName?.let { PersonPageChange.Merged(it, group = false) }
    is PeopleReviewAction.AssignCluster -> intoName?.let { PersonPageChange.Merged(it, group = true) }
    else -> null
}

/**
 * One Undo the message line may offer: the exact committed write [token]
 * (durable, generation-bound, #1750), what it changed, and where the page
 * goes once it is undone (a first name: back to the unnamed group).
 */
internal data class PersonPageUndoPlan(
    val token: PeopleUndoToken,
    val change: PersonPageChange,
    val returnTo: NativePersonAlbumRequest?
)

/** The line for one review outcome: its text and, only for a durable inverse, its Undo. */
internal sealed interface PersonPageFeedback {
    val text: String
    data class Done(override val text: String, val undo: PersonPageUndoPlan?) : PersonPageFeedback
    /** [code]/[detail]/[error] keep the host's full reason for the log. */
    data class Refused(override val text: String, val code: String, val detail: String,
                       val error: Throwable?) : PersonPageFeedback
}

internal fun personPageFeedback(
    outcome: PeopleReviewOutcome,
    change: PersonPageChange?,
    returnTo: NativePersonAlbumRequest? = null
): PersonPageFeedback? = when (outcome) {
    is PeopleReviewOutcome.Refused -> PersonPageFeedback.Refused(
        personRefusalText(outcome.code), outcome.code, outcome.detail, outcome.error)
    is PeopleReviewOutcome.Accepted -> change?.let {
        PersonPageFeedback.Done(it.done,
            outcome.undo?.let { token -> PersonPageUndoPlan(token, it, returnTo) })
    }
}

/** The line after tapping Undo on [plan]. */
internal fun personUndoFeedback(outcome: PeopleReviewOutcome, plan: PersonPageUndoPlan): PersonPageFeedback =
    when (outcome) {
        is PeopleReviewOutcome.Accepted -> PersonPageFeedback.Done(plan.change.undone, null)
        is PeopleReviewOutcome.Refused -> PersonPageFeedback.Refused(
            personUndoRefusalText(outcome.code), outcome.code, outcome.detail, outcome.error)
    }

/**
 * Why a person-page write was refused, in plain words; nothing was written.
 * Codes are [PeopleDiscoveryHost.reviewWithResult]'s plus the page's own
 * NOT_LOADED and NO_ACTION. An unknown code keeps the code in the text, so
 * the reason is never a bare "error".
 */
internal fun personRefusalText(code: String): String = when (code) {
    "NOT_LOADED" -> "People is still loading. Nothing was changed. Try again in a moment."
    "STALE_SNAPSHOT", "COMMIT_STALE" -> "People was updating. Nothing was changed. Try again."
    "SCOPE_REPLACED" -> "Photo access changed. Nothing was changed."
    PersonGroupsEdit.UNREADABLE -> "Your roles and associations could not be read. Nothing was changed."
    PersonGroupsEdit.CHANGED -> "This was changed in the meantime. Nothing was saved. Close it and try again."
    PersonGroupsEdit.NOT_SAVED -> "Couldn't save this change. Nothing was changed."
    "NO_ACTION", "INVALID_ACTION" -> "This change no longer fits these faces. Nothing was changed."
    "REDUCER_EXCEPTION", "COMMIT_EXCEPTION" -> "Couldn't save this change. Nothing was changed."
    else -> "Couldn't save this change ($code). Nothing was changed."
}

/** Why an Undo was refused; the earlier change stays as it is. */
internal fun personUndoRefusalText(code: String): String = when (code) {
    "UNDO_EXPIRED", "UNDO_REPLACED", "UNDO_STALE", "INVERSE_MISMATCH" ->
        "Can't undo: People changed since. Nothing was changed."
    "SCOPE_REPLACED" -> "Can't undo: photo access changed. Nothing was changed."
    "REVIEW_UNAVAILABLE" -> "Can't undo while People is loading. Nothing was changed."
    "RELOAD_EXCEPTION", "JOURNAL_EXCEPTION", "INVERSE_EXCEPTION", "UNDO_COMMIT_EXCEPTION", PersonGroupsEdit.NOT_SAVED ->
        "Couldn't undo. Nothing was changed."
    else -> "Couldn't undo ($code). Nothing was changed."
}
