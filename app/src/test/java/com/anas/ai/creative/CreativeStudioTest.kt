package com.anas.ai.creative

import com.anas.ai.creative.engine.CodeGenerationEngine
import com.anas.ai.creative.engine.CodeValidator
import com.anas.ai.creative.engine.CreativeStudioEngine
import com.anas.ai.creative.models.FileGenerationStatus
import com.anas.ai.creative.models.ProjectFile
import com.anas.ai.creative.models.ProjectFileLanguage
import com.anas.ai.creative.models.ValidationIssue
import com.anas.ai.creative.storage.CreativeProjectStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeStudioTest {

    @Test
    fun normalizeRelativePath_blocksTraversalAndInvalidPaths() {
        assertEquals("index.html", CreativeProjectStorage.normalizeRelativePath("index.html"))
        assertEquals("assets/logo.svg", CreativeProjectStorage.normalizeRelativePath("./assets/logo.svg"))
        assertNull(CreativeProjectStorage.normalizeRelativePath("../secret.txt"))
        assertNull(CreativeProjectStorage.normalizeRelativePath("/etc/passwd"))
        assertNull(CreativeProjectStorage.normalizeRelativePath("assets/../../evil.js"))
        assertNull(CreativeProjectStorage.normalizeRelativePath("foo\u0000bar.html"))
        assertNull(CreativeProjectStorage.normalizeRelativePath("   "))
    }

    @Test
    fun sanitizeSlug_producesSafeAsciiName() {
        assertEquals("Coffee_Shop", CreativeProjectStorage.sanitizeSlug("Coffee Shop!"))
        val bn = CreativeProjectStorage.sanitizeSlug("কফি শপ")
        assertTrue(bn.startsWith("Project_"))
    }

    @Test
    fun inlineLocalAssets_inlinesCssJsAndSvgSafely() {
        val html = """
            <!DOCTYPE html><html><head>
            <meta name="viewport" content="width=device-width, initial-scale=1.0">
            <link rel="stylesheet" href="style.css">
            </head><body>
            <img src="assets/icon.svg">
            <script src="script.js"></script>
            </body></html>
        """.trimIndent()
        val files = listOf(
            ProjectFile("index.html", ProjectFileLanguage.HTML, html, FileGenerationStatus.READY),
            ProjectFile("style.css", ProjectFileLanguage.CSS, "body { color: #fff; }", FileGenerationStatus.READY),
            ProjectFile("script.js", ProjectFileLanguage.JAVASCRIPT, "const s = '</script>';", FileGenerationStatus.READY),
            ProjectFile("assets/icon.svg", ProjectFileLanguage.SVG, "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 10 10\"></svg>", FileGenerationStatus.READY)
        )
        val bundled = CreativeProjectStorage.inlineLocalAssets(html, files)
        assertTrue(bundled.contains("<style data-bundled=\"style.css\">"))
        assertTrue(bundled.contains("body { color: #fff; }"))
        assertTrue(bundled.contains("<script data-bundled=\"script.js\">"))
        assertTrue(bundled.contains("<\\/script>"))
        assertTrue(bundled.contains("data:image/svg+xml;base64,"))
    }

    @Test
    fun stripCodeFences_removesMarkdownWrappers() {
        assertEquals("<h1>Hi</h1>", CodeGenerationEngine.stripCodeFences("```html\n<h1>Hi</h1>\n```"))
        assertEquals("const x = 1;", CodeGenerationEngine.stripCodeFences("```javascript\nconst x = 1;\n```"))
        assertEquals("body{}", CodeGenerationEngine.stripCodeFences("body{}"))
    }

    @Test
    fun codeValidator_catchesErrorsSecretLeaksAndMissingRefs() {
        val valid = listOf(
            ProjectFile(
                "index.html",
                ProjectFileLanguage.HTML,
                "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width\"><link rel=\"stylesheet\" href=\"style.css\"></head><body><script src=\"script.js\"></script></body></html>",
                FileGenerationStatus.READY
            ),
            ProjectFile("style.css", ProjectFileLanguage.CSS, ":root { --a: 1; }", FileGenerationStatus.READY),
            ProjectFile("script.js", ProjectFileLanguage.JAVASCRIPT, "function hi() { return '{ignored}'; }", FileGenerationStatus.READY)
        )
        val cleanIssues = CodeValidator.validate(valid)
        assertTrue(cleanIssues.none { it.severity == ValidationIssue.Severity.ERROR })
        assertTrue(cleanIssues.isEmpty())

        val leak = listOf(
            ProjectFile(
                "index.html",
                ProjectFileLanguage.HTML,
                "<!DOCTYPE html><html><body></body></html>",
                FileGenerationStatus.READY
            ),
            ProjectFile(
                "script.js",
                ProjectFileLanguage.JAVASCRIPT,
                "const k = 'AIzaSyFakeKeyValue12345678901234567890';",
                FileGenerationStatus.READY
            )
        )
        val leakIssues = CodeValidator.validate(leak)
        assertTrue(leakIssues.any { it.severity == ValidationIssue.Severity.ERROR })

        val missingRef = listOf(
            ProjectFile(
                "index.html",
                ProjectFileLanguage.HTML,
                "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width\"><link rel=\"stylesheet\" href=\"missing.css\"></head><body></body></html>",
                FileGenerationStatus.READY
            )
        )
        val refIssues = CodeValidator.validate(missingRef)
        assertNotNull(refIssues.firstOrNull { it.message.contains("missing.css") })
    }

    @Test
    fun computeRealPercent_scalesMonotonically() {
        assertEquals(18, CreativeStudioEngine.computeRealPercent(0, 4, 18, 70))
        assertEquals(53, CreativeStudioEngine.computeRealPercent(2, 4, 18, 70))
        assertEquals(88, CreativeStudioEngine.computeRealPercent(4, 4, 18, 70))
        assertFalse(CreativeStudioEngine.computeRealPercent(4, 4, 18, 70) > 99)
    }
}
