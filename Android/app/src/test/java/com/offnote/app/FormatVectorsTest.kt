package com.offnote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.yaml.snakeyaml.Yaml
import java.io.File
import java.time.LocalDateTime

/**
 * Golden vectors shared with the Qt client (`spec/vectors/format.json`).
 * The path comes from the `offnote.spec.dir` system property set in
 * app/build.gradle.kts; a missing file is a failure, never a skip.
 * JSON is loaded with SnakeYAML (JSON is valid YAML) because org.json is a
 * stub in local unit tests.
 */
class FormatVectorsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Suppress("UNCHECKED_CAST")
    private fun cases(): List<Map<String, Any?>> {
        val dir = System.getProperty("offnote.spec.dir")
            ?: throw AssertionError("offnote.spec.dir is not set (run through Gradle)")
        val file = File(dir, "vectors/format.json")
        assertTrue("missing golden vectors: ${file.path}", file.isFile)
        val root = Yaml().load<Map<String, Any?>>(file.readText(Charsets.UTF_8))
        val cases = root["cases"] as List<Map<String, Any?>>
        assertTrue("format.json has no cases", cases.isNotEmpty())
        return cases
    }

    @Test
    fun everyCase_bulletFileNamesAndHeader() {
        for (case in cases()) {
            val name = case["name"] as String
            val text = case["text"] as String
            val local = LocalDateTime.parse(case["local_time"] as String)
            assertEquals(name, case["bullet"], NoteDelivery.formatNote(text, local))
            assertEquals(name, case["markdown_file"], NoteDelivery.markdownFileName(local))
            assertEquals(name, case["logseq_file"], NoteDelivery.logseqFileName(local))
            assertEquals(name, case["markdown_header"], NoteDelivery.markdownHeader(local))
        }
    }

    @Test
    fun everyCase_writtenFilesMatch() {
        for (case in cases()) {
            val name = case["name"] as String
            val text = case["text"] as String
            val local = LocalDateTime.parse(case["local_time"] as String)
            val bullet = case["bullet"] as String

            val md = temp.newFolder()
            NoteDelivery.appendFileBased(md, logseq = false, data = text, local = local)
            NoteDelivery.appendFileBased(md, logseq = false, data = text, local = local)
            // Header only once, when the file is created.
            assertEquals(
                name,
                "${case["markdown_header"]}$bullet\n$bullet\n",
                File(md, case["markdown_file"] as String).readText(Charsets.UTF_8),
            )

            val graph = temp.newFolder()
            NoteDelivery.appendFileBased(graph, logseq = true, data = text, local = local)
            assertEquals(name, "$bullet\n", File(graph, case["logseq_file"] as String).readText(Charsets.UTF_8))
        }
    }

    @Test
    fun existingEntriesAreNotRewritten() {
        val md = temp.newFolder()
        val local = LocalDateTime.parse("2026-03-08T14:05:09")
        val file = File(md, NoteDelivery.markdownFileName(local))
        // An older Android file with the previous `## HH:mm:ss` layout.
        val old = "# Sunday, March 8 2026\n## 10:00:00\n\nold note\n\n"
        file.writeText(old)
        NoteDelivery.appendFileBased(md, logseq = false, data = "new", local = local)
        assertEquals("$old- 14:05:09 new\n", file.readText())
    }
}
