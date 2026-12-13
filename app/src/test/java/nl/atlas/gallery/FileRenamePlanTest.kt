package nl.atlas.gallery

import org.junit.Assert.*
import org.junit.Test

class FileRenamePlanTest {
    @Test fun extensionAndMediaTypeStayFixed() {
        assertEquals(".jpg", fileRenameExtension("winter.jpg"))
        assertEquals("winter", fileRenameStem("winter.jpg"))
        assertEquals(FileNameRenameDecision.Ready("new name.jpg"),
            planFileNameRename("winter.jpg", "new name", emptySet()))
        assertEquals(FileNameRenameDecision.Ready("trip.tar.gz"),
            planFileNameRename("original.gz", "trip.tar", emptySet()))
        assertEquals(FileNameRenameDecision.Ready("newmovie.mp4"),
            planFileNameRename("movie.mp4", "newmovie", emptySet()))
    }
    @Test fun rejectsNoChangeAndSameFolderCollisionCaseInsensitive() {
        assertTrue(planFileNameRename("file.jpg", "file", emptySet()) is FileNameRenameDecision.Refused)
        assertTrue(planFileNameRename("file.jpg", "new", setOf("NEW.JPG")) is FileNameRenameDecision.Refused)
    }
    @Test fun refusesPathsInvalidAndLongNames() {
        listOf("", " ", "../bad", "a/b", "a\\b", "foo:bar", "a\u0001b", ".hidden", "name.", "x".repeat(256))
            .forEach { input ->
                assertTrue("accepted $input", planFileNameRename("old.jpg", input, emptySet())
                    is FileNameRenameDecision.Refused)
            }
    }
    @Test fun leadingDotNamesTheSameProblemAsFolderRename() {
        assertEquals(FileNameRenameDecision.Refused("Names can't start with a dot"),
            planFileNameRename("old.jpg", ".hidden", emptySet()))
        assertEquals(FileNameRenameDecision.Refused("Enter a file name without path characters"),
            planFileNameRename("old.jpg", "a/b", emptySet()))
    }
    @Test fun extensionlessFilesRemainExtensionless() {
        assertEquals("", fileRenameExtension("README"))
        assertEquals(FileNameRenameDecision.Ready("notes"),
            planFileNameRename("README", "notes", emptySet()))
    }
}
