package com.shomer.contacts.helpers

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFilenameFocusWiringTest {
    private fun check(dialog: String, field: String) {
        val path = "src/main/kotlin/com/shomer/contacts/dialogs/$dialog.kt"
        val code = listOf(File(path), File("app/$path")).first { it.isFile }.readText()
        val focus = "binding.$field.requestFocus()"
        for (reason in listOf("empty_name", "name_taken", "invalid_name")) {
            val branch = code.substringAfter("R.string.$reason)").substringBefore("}")
            assertTrue("$dialog should return focus after $reason", branch.contains(focus))
            if (reason == "name_taken") {
                assertTrue("Filename collision must still stop the submission", branch.contains("return@setOnClickListener"))
            }
        }
        val ready = code.indexOf(".adapter == null")
        val filenameCheck = code.indexOf("filename.isEmpty()")
        assertTrue("Existing account readiness guard stays before filename handling", ready >= 0 && filenameCheck > ready)
    }

    @Test fun manualExportReturnsFocusForARejectedFilename() =
        check("ExportContactsDialog", "exportContactsFilename")

    @Test fun automaticBackupReturnsFocusForARejectedFilename() =
        check("ManageAutoBackupsDialog", "backupContactsFilename")
}
