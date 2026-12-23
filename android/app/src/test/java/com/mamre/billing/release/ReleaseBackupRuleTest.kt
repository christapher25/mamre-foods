package com.mamre.billing.release

import com.mamre.build.ReleaseManifestRules
import org.junit.Assert.assertEquals
import org.junit.Test

/** Doc 1 A-26: the release backs up, and only through our two rule files (ReleaseManifestRules.backupProblems, run by verifyReleaseComponents). */
class ReleaseBackupRuleTest {
    private val on = "android:allowBackup=\"true\""
    private val rules = "android:dataExtractionRules=\"@xml/data_extraction_rules\""
    private val oldRules = "android:fullBackupContent=\"@xml/backup_rules\""

    private fun problems(attrs: String) = ReleaseManifestRules.backupProblems(
        """<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application $attrs><activity android:name="x"/></application></manifest>""",
    ).size

    @Test fun backupOnWithBothRuleFilesIsClean() = assertEquals(0, problems("$on $rules $oldRules"))

    @Test fun backupOffIsRejected() = assertEquals(1, problems("android:allowBackup=\"false\" $rules $oldRules"))

    @Test fun aMissingRuleFileIsRejectedBecauseAndroidWouldCopyEverything() {
        assertEquals(1, problems("$on $rules"))
        assertEquals(1, problems("$on $oldRules"))
        assertEquals(3, problems(""))
    }
}
