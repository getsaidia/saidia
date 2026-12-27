// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Nothing Saidia keeps goes into the phone's backup or to a new phone: the privacy policy says so.
 * Reads the manifest and both rules files as they are in the source.
 */
class BackupRulesTest {

    private val everything = setOf("root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref")

    private fun xml(path: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/$path")).documentElement

    private fun children(e: Element): List<Element> =
        (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }

    /** Only excludes, each of a whole domain, and every domain there is. An include would let files back in. */
    private fun assertAllLeftOut(section: Element) {
        val rules = children(section)
        assertEquals(section.tagName, setOf("exclude"), rules.map { it.tagName }.toSet())
        assertEquals(section.tagName, setOf("."), rules.map { it.getAttribute("path") }.toSet())
        assertEquals(section.tagName, everything, rules.map { it.getAttribute("domain") }.toSet())
    }

    @Test fun `the manifest turns backup off and names both rules files`() {
        val app = children(xml("AndroidManifest.xml")).single { it.tagName == "application" }
        assertEquals("false", app.getAttribute("android:allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.getAttribute("android:dataExtractionRules"))
        assertEquals("@xml/full_backup_content", app.getAttribute("android:fullBackupContent"))
    }

    @Test fun `Android 12 and later leaves everything out of backup and of a move to a new phone`() {
        val rules = xml("res/xml/data_extraction_rules.xml")
        assertEquals("data-extraction-rules", rules.tagName)
        val sections = children(rules)
        // A missing section means Android copies everything that way.
        assertEquals(listOf("cloud-backup", "device-transfer"), sections.map { it.tagName })
        sections.forEach(::assertAllLeftOut)
    }

    @Test fun `Android 11 and earlier leaves everything out too`() {
        val rules = xml("res/xml/full_backup_content.xml")
        assertEquals("full-backup-content", rules.tagName)
        assertAllLeftOut(rules)
    }
}
