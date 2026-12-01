package nl.atlas.gallery

import org.junit.Assert.fail
import org.junit.Test

class CIReportUploadProofTest {
    @Test fun intentionalFailureProvesJvmReportUpload() {
        fail("Intentional CI-REPORT-1 proof failure; remove this test after verifying the artifact.")
    }
}
