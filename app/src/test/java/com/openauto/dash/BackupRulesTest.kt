package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * api_keys.xml went out with Android's cloud backup and device transfer for months while
 * SetupBackup already kept it off the USB stick: the two backup files must exclude the same
 * secrets. Only the secret files are pinned here; SetupBackup.SKIP_FILES also lists this
 * unit's own state, whose backup is a separate decision.
 */
class BackupRulesTest {
    private val secrets = setOf("ai_prefs.xml", "api_keys.xml", "phone_link.xml", "display_link.xml")

    private fun xml(name: String) =
        listOf(File("src/main/res/xml/$name"), File("app/src/main/res/xml/$name")).first { it.exists() }.readText()

    private fun excluded(text: String) =
        Regex("""<exclude domain="sharedpref" path="([^"]+)"""").findAll(text).map { it.groupValues[1] }.toSet()

    @Test
    fun everyBackupPathLeavesTheSecretsBehind() {
        val old = excluded(xml("backup_rules.xml"))
        val rules = xml("data_extraction_rules.xml")
        val cloud = excluded(rules.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>"))
        val transfer = excluded(rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>"))
        assertEquals(old, cloud)
        assertEquals(old, transfer)
        assertTrue("missing: ${secrets - old}", old.containsAll(secrets))
    }
}
