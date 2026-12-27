package com.example.aria.audit

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Source-level privacy assertion; no Android resource runtime is needed. */
class AuditBackupRulesTest {

    @Test
    fun `audit data lock and temp are excluded from cloud backup and device transfer`() {
        assertExcludedInSections(
            "backup_rules.xml",
            listOf("full-backup-content")
        )
        assertExcludedInSections(
            "data_extraction_rules.xml",
            listOf("cloud-backup", "device-transfer")
        )
    }

    private fun assertExcludedInSections(fileName: String, sections: List<String>) {
        val document = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(rulesFile(fileName))
        sections.forEach { sectionName ->
            val section = document.getElementsByTagName(sectionName).item(0) as Element
            val paths = mutableSetOf<String>()
            val excludes = section.getElementsByTagName("exclude")
            for (index in 0 until excludes.length) {
                val exclude = excludes.item(index) as Element
                if (exclude.getAttribute("domain") == "file") {
                    paths += exclude.getAttribute("path")
                }
            }
            listOf(AUDIT_FILE_NAME, AUDIT_TEMP_FILE_NAME, AUDIT_LOCK_FILE_NAME).forEach { name ->
                assertTrue(
                    "$fileName/$sectionName must exclude $name; paths=$paths",
                    name in paths
                )
            }
        }
    }

    private fun rulesFile(name: String): File {
        val candidates = listOf(
            File("app/src/main/res/xml/$name"),
            File("src/main/res/xml/$name")
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("Cannot find $name; candidates=$candidates")
    }
}
