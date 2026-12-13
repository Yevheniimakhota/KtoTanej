package pl.ktotaniej

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Kopia zapasowa (allowBackup=true) obejmuje tylko dane użytkownika: data.json i zdjęcia (oraz wybrany język),
 * bez plików ofert i pobranych aktualizacji – na Androidzie 12+ (dataExtractionRules) i starszych (fullBackupContent).
 */
class BackupRulesTest {

    private val res = File("src/main/res/xml")

    private fun xml(file: File): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement

    private fun includes(section: Element): List<String> {
        val nodes = section.getElementsByTagName("include")
        return (0 until nodes.length).map { nodes.item(it) as Element }.map { it.getAttribute("domain") + ":" + it.getAttribute("path") }
    }

    private val expected = listOf("file:data.json", "file:images/", "sharedpref:app_language.xml")

    @Test
    fun manifestPointsToBothRuleFiles() {
        val app = xml(File("src/main/AndroidManifest.xml")).getElementsByTagName("application").item(0) as Element
        val android = "http://schemas.android.com/apk/res/android"
        assertEquals("true", app.getAttributeNS(android, "allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.getAttributeNS(android, "dataExtractionRules"))
        assertEquals("@xml/backup_rules", app.getAttributeNS(android, "fullBackupContent"))
    }

    @Test
    fun onlyUserDataIsBackedUp() {
        val old = xml(File(res, "backup_rules.xml"))
        assertEquals(expected, includes(old))
        val rules = xml(File(res, "data_extraction_rules.xml"))
        for (name in listOf("cloud-backup", "device-transfer")) {
            val section = rules.getElementsByTagName(name).item(0) as Element
            assertEquals(name, expected, includes(section))
        }
        // pliki ofert i aktualizacje nigdzie nie są dołączane
        val all = includes(old) + includes(rules)
        assertTrue(all.none { "offers" in it || "offer-feed" in it || "updates" in it || it.startsWith("root:") })
    }
}
