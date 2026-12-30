package com.anas.ai.creative.storage

import android.content.Context
import com.anas.ai.creative.models.CreativeProject
import com.anas.ai.creative.models.FileGenerationStatus
import com.anas.ai.creative.models.ProjectFile
import com.anas.ai.creative.models.ProjectFileLanguage
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * অ্যাপ-স্পেসিফিক নিরাপদ স্টোরেজে Creative Studio প্রজেক্ট সংরক্ষণ ও পরিচালনা করে।
 * পথ: `<filesDir>/ANAS_AI/CreativeStudio/Projects/<UniqueSlug>/`
 * কোনো অপ্রয়োজনীয় ব্রড স্টোরেজ পারমিশন লাগে না এবং পাথ ট্রাভার্সাল সম্পূর্ণভাবে ব্লক করা হয়।
 */
class CreativeProjectStorage(context: Context) {

    private val baseDir: File = File(context.filesDir, BASE_RELATIVE_PATH).also { it.mkdirs() }
    val projectsRoot: File = File(baseDir, "Projects").also { it.mkdirs() }
    private val exportsDir: File = File(context.cacheDir, "creative_exports").also { it.mkdirs() }
    private val historyFile: File = File(baseDir, HISTORY_FILE_NAME)

    /** নিরাপদ, ইউনিক প্রজেক্ট ডিরেক্টরি তৈরি করে (আগের কোনো প্রজেক্ট ওভাররাইট না করে)। */
    fun createProjectDirectory(requestedSlug: String, overwriteExisting: Boolean = false): File {
        val baseSlug = sanitizeSlug(requestedSlug)
        var candidate = File(projectsRoot, baseSlug)
        if (!overwriteExisting) {
            var suffix = 2
            while (candidate.exists()) {
                candidate = File(projectsRoot, "${baseSlug}_$suffix")
                suffix++
            }
        }
        val canonicalRoot = projectsRoot.canonicalPath
        if (!candidate.canonicalPath.startsWith(canonicalRoot + File.separator)) {
            throw SecurityException("Invalid project directory path")
        }
        candidate.mkdirs()
        return candidate
    }

    /**
     * প্রজেক্ট ডিরেক্টরির ভেতরে একটি নিরাপদ ফাইল পাথ রিটার্ন করে।
     * `../`, leading `/`, `\`, বা null byte থাকলে `null` দেয়।
     */
    fun resolveSafeFile(projectDir: File, relativePath: String): File? {
        val normalized = normalizeRelativePath(relativePath) ?: return null
        return try {
            val rootCanonical = projectDir.canonicalPath
            val target = File(projectDir, normalized)
            val targetCanonical = target.canonicalPath
            if (targetCanonical == rootCanonical || targetCanonical.startsWith(rootCanonical + File.separator)) {
                target
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** প্রজেক্টের একক ফাইল নিরাপদে ডিস্কে লেখে। */
    fun writeProjectFile(projectDir: File, relativePath: String, content: String): File {
        val safeTarget = resolveSafeFile(projectDir, relativePath)
            ?: throw SecurityException("Unsafe file path blocked: $relativePath")
        safeTarget.parentFile?.mkdirs()
        safeTarget.writeText(content, Charsets.UTF_8)
        return safeTarget
    }

    /** প্রজেক্ট ও তার সব ফাইল ডিস্কে ও হিস্ট্রি ইনডেক্সে সংরক্ষণ করে। */
    fun saveProject(project: CreativeProject): CreativeProject {
        val projectDir = File(project.projectDirPath)
        ensureInsideProjectsRoot(projectDir)
        projectDir.mkdirs()

        val savedFiles = project.files.map { file ->
            if (file.status == FileGenerationStatus.READY || file.content.isNotEmpty()) {
                writeProjectFile(projectDir, file.relativePath, file.content)
            }
            file
        }

        // মাল্টি-ফাইল প্রজেক্টের জন্য নিরাপদ ব্রাউজার-কম্প্যাটিবল সিঙ্গেল-ফাইল বান্ডেল তৈরি করি
        val bundleFile = buildLaunchBundle(projectDir, project.entryFile, savedFiles)
        val updated = project.copy(
            files = savedFiles,
            bundleFilePath = bundleFile?.absolutePath,
            updatedAtMs = System.currentTimeMillis()
        )

        writeProjectFile(projectDir, META_FILE_NAME, updated.toJson().toString(2))
        upsertHistory(updated)
        return updated
    }

    /**
     * এক্সটার্নাল Android ব্রাউজারে (`content://`) CSS/JS/SVG সব ঠিকমতো কাজ করার জন্য
     * `_launch/index.html` বান্ডেল তৈরি করে। মূল সোর্স ফাইলগুলো আলাদা ফোল্ডারেই অক্ষত থাকে।
     */
    fun buildLaunchBundle(
        projectDir: File,
        entryFile: String,
        files: List<ProjectFile>
    ): File? {
        val htmlFile = files.firstOrNull {
            it.relativePath.equals(entryFile, ignoreCase = true)
        } ?: files.firstOrNull { it.language == ProjectFileLanguage.HTML } ?: return null

        if (htmlFile.content.isBlank()) return null

        val bundledHtml = inlineLocalAssets(htmlFile.content, files)
        val launchTarget = resolveSafeFile(projectDir, "$LAUNCH_DIR_NAME/index.html") ?: return null
        launchTarget.parentFile?.mkdirs()
        launchTarget.writeText(bundledHtml, Charsets.UTF_8)
        return launchTarget
    }

    /** হিস্ট্রি থেকে সব সংরক্ষিত প্রজেক্ট তালিকা (সর্বশেষ আপডেট আগে)। */
    fun listProjects(): List<CreativeProject> {
        val out = mutableListOf<CreativeProject>()
        val dirs = projectsRoot.listFiles { f -> f.isDirectory }?.sortedByDescending { it.lastModified() }
            ?: emptyList()
        for (dir in dirs) {
            val loaded = loadProjectFromDir(dir)
            if (loaded != null) out += loaded
        }
        return out.sortedByDescending { it.updatedAtMs }
    }

    /** নির্দিষ্ট প্রজেক্ট ডিরেক্টরি থেকে মেটাডেটা ও সব আসল সোর্স ফাইল লোড করে। */
    fun loadProjectFromDir(projectDir: File): CreativeProject? {
        return try {
            ensureInsideProjectsRoot(projectDir)
            val metaFile = File(projectDir, META_FILE_NAME)
            if (!metaFile.exists()) return null
            val json = JSONObject(metaFile.readText(Charsets.UTF_8))
            val filesArr = json.optJSONArray("files") ?: JSONArray()
            val contents = mutableMapOf<String, String>()
            for (i in 0 until filesArr.length()) {
                val rel = filesArr.optJSONObject(i)?.optString("relativePath").orEmpty()
                val f = resolveSafeFile(projectDir, rel)
                if (f != null && f.exists() && f.isFile) {
                    contents[rel] = f.readText(Charsets.UTF_8)
                }
            }
            val bundleCandidate = File(projectDir, "$LAUNCH_DIR_NAME/index.html")
            CreativeProject.fromJson(json, contents).copy(
                projectDirPath = projectDir.absolutePath,
                bundleFilePath = bundleCandidate.takeIf { it.exists() }?.absolutePath
            )
        } catch (_: Throwable) {
            null
        }
    }

    /** প্রজেক্ট মুছে ফেলে (শুধুমাত্র projectsRoot-এর ভেতরেই)। */
    fun deleteProject(project: CreativeProject): Boolean {
        return try {
            val dir = File(project.projectDirPath)
            ensureInsideProjectsRoot(dir)
            val deleted = dir.deleteRecursively()
            removeFromHistory(project.id)
            deleted
        } catch (_: Throwable) {
            false
        }
    }

    /** প্রজেক্টটি শেয়ার/ব্যাকআপ করার জন্য একটি ZIP ফাইল তৈরি করে। */
    fun exportProjectAsZip(project: CreativeProject): File? {
        return try {
            val dir = File(project.projectDirPath)
            ensureInsideProjectsRoot(dir)
            if (!dir.exists()) return null
            exportsDir.mkdirs()
            val zipFile = File(exportsDir, "${sanitizeSlug(project.slug)}.zip")
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                dir.walkTopDown()
                    .filter { it.isFile }
                    .filter { file ->
                        val rel = file.relativeTo(dir).invariantSeparatorsPath
                        rel != META_FILE_NAME && !rel.startsWith("$LAUNCH_DIR_NAME/")
                    }
                    .forEach { file ->
                        val rel = file.relativeTo(dir).invariantSeparatorsPath
                        zos.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
            }
            zipFile
        } catch (_: Throwable) {
            null
        }
    }

    /** FileProvider-এর জন্য একটি পাথ অবশ্যই projectsRoot বা exportsDir-এর ভেতরে কি না যাচাই করে। */
    fun isFileShareable(file: File): Boolean {
        return try {
            val canon = file.canonicalPath
            val projectsCanon = projectsRoot.canonicalPath
            val exportsCanon = exportsDir.canonicalPath
            canon.startsWith(projectsCanon + File.separator) || canon.startsWith(exportsCanon + File.separator)
        } catch (_: Throwable) {
            false
        }
    }

    private fun ensureInsideProjectsRoot(dir: File) {
        val rootCanon = projectsRoot.canonicalPath
        val dirCanon = dir.canonicalPath
        if (!dirCanon.startsWith(rootCanon + File.separator)) {
            throw SecurityException("Access outside Creative Studio projects directory is forbidden")
        }
    }

    private fun upsertHistory(project: CreativeProject) {
        try {
            val arr = if (historyFile.exists()) {
                JSONArray(historyFile.readText(Charsets.UTF_8))
            } else {
                JSONArray()
            }
            val updated = JSONArray()
            updated.put(
                JSONObject()
                    .put("id", project.id)
                    .put("name", project.name)
                    .put("slug", project.slug)
                    .put("category", project.category.key)
                    .put("projectDirPath", project.projectDirPath)
                    .put("updatedAtMs", project.updatedAtMs)
            )
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("id") != project.id) updated.put(item)
            }
            historyFile.writeText(updated.toString(2), Charsets.UTF_8)
        } catch (_: Throwable) {
            // নন-ফ্যাটাল হিস্ট্রি ইনডেক্স এরর
        }
    }

    private fun removeFromHistory(projectId: String) {
        try {
            if (!historyFile.exists()) return
            val arr = JSONArray(historyFile.readText(Charsets.UTF_8))
            val filtered = JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("id") != projectId) filtered.put(item)
            }
            historyFile.writeText(filtered.toString(2), Charsets.UTF_8)
        } catch (_: Throwable) {}
    }

    companion object {
        const val BASE_RELATIVE_PATH = "ANAS_AI/CreativeStudio"
        const val META_FILE_NAME = "project_meta.json"
        const val LAUNCH_DIR_NAME = "_launch"
        const val HISTORY_FILE_NAME = "projects_history.json"

        fun sanitizeSlug(raw: String): String {
            val ascii = raw.trim()
                .replace(Regex("[^a-zA-Z0-9_-]+"), "_")
                .trim('_', '-')
                .take(40)
            return ascii.ifBlank { "Project_${System.currentTimeMillis() % 100_000}" }
        }

        fun normalizeRelativePath(raw: String): String? {
            if (raw.isBlank() || raw.contains('\u0000')) return null
            val cleaned = raw.trim()
                .replace('\\', '/')
                .removePrefix("./")
            if (cleaned.startsWith("/") || cleaned.contains(":")) return null
            val segments = cleaned.split('/').filter { it.isNotEmpty() }
            if (segments.isEmpty()) return null
            if (segments.any { it == ".." || it == "." }) return null
            if (segments.any { seg -> seg.any { c -> c < ' ' || c == '<' || c == '>' || c == '"' || c == '|' || c == '?' || c == '*' } }) {
                return null
            }
            return segments.joinToString("/")
        }

        /**
         * স্থানীয় `<link rel="stylesheet">`, `<script src="...">`, এবং `assets/*.svg` রেফারেন্সগুলোকে
         * নিরাপদে ইনলাইন করে একটি সিঙ্গেল-ফাইল ব্রাউজার বান্ডেল তৈরি করে।
         */
        fun inlineLocalAssets(html: String, files: List<ProjectFile>): String {
            val byLowerPath = files.associateBy { it.relativePath.lowercase(Locale.ROOT).removePrefix("./") }
            var result = html

            // CSS <link ... href="style.css"> -> <style>...</style>
            val linkRegex = Regex(
                """<link\b[^>]*rel\s*=\s*["']stylesheet["'][^>]*href\s*=\s*["']([^"']+)["'][^>]*\/?>""",
                RegexOption.IGNORE_CASE
            )
            val linkRegexAlt = Regex(
                """<link\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*rel\s*=\s*["']stylesheet["'][^>]*\/?>""",
                RegexOption.IGNORE_CASE
            )
            val cssReplacer: (MatchResult) -> CharSequence = { mr ->
                val href = mr.groupValues[1].trim().removePrefix("./")
                val css = byLowerPath[href.lowercase(Locale.ROOT)]
                if (css != null && css.language == ProjectFileLanguage.CSS) {
                    "<style data-bundled=\"$href\">\n${css.content}\n</style>"
                } else {
                    mr.value
                }
            }
            result = linkRegex.replace(result, cssReplacer)
            result = linkRegexAlt.replace(result, cssReplacer)

            // JS <script ... src="script.js"></script> -> <script>...</script>
            val scriptRegex = Regex(
                """<script\b[^>]*src\s*=\s*["']([^"']+)["'][^>]*>\s*</script>""",
                RegexOption.IGNORE_CASE
            )
            result = scriptRegex.replace(result) { mr ->
                val src = mr.groupValues[1].trim().removePrefix("./")
                val js = byLowerPath[src.lowercase(Locale.ROOT)]
                if (js != null && js.language == ProjectFileLanguage.JAVASCRIPT) {
                    // </script> এর ভেতরে থাকা সম্ভাব্য স্ক্রিপ্ট ক্লোজার এস্কেপ করি
                    val safeJs = js.content.replace("</script>", "<\\/script>", ignoreCase = true)
                    "<script data-bundled=\"$src\">\n$safeJs\n</script>"
                } else {
                    mr.value
                }
            }

            // Local SVG assets in <img src="assets/foo.svg"> -> data:image/svg+xml;base64,...
            val svgImgRegex = Regex(
                """src\s*=\s*["']([^"']+\.svg)["']""",
                RegexOption.IGNORE_CASE
            )
            result = svgImgRegex.replace(result) { mr ->
                val src = mr.groupValues[1].trim().removePrefix("./")
                val svg = byLowerPath[src.lowercase(Locale.ROOT)]
                if (svg != null && svg.language == ProjectFileLanguage.SVG && svg.content.isNotBlank()) {
                    val encoded = java.util.Base64.getEncoder().encodeToString(svg.content.toByteArray(Charsets.UTF_8))
                    "src=\"data:image/svg+xml;base64,$encoded\""
                } else {
                    mr.value
                }
            }

            return result
        }
    }
}
