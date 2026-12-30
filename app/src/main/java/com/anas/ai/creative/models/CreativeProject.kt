package com.anas.ai.creative.models

import org.json.JSONArray
import org.json.JSONObject

enum class ProjectCategory(val key: String, val labelBn: String) {
    WEBSITE("website", "ওয়েবসাইট"),
    LANDING_PAGE("landing_page", "ল্যান্ডিং পেজ"),
    GAME("game", "HTML5 গেম"),
    PORTFOLIO("portfolio", "পোর্টফোলিও"),
    DASHBOARD("dashboard", "ড্যাশবোর্ড"),
    CALCULATOR("calculator", "ইন্টারঅ্যাক্টিভ টুল"),
    ECOMMERCE("ecommerce", "ই-কমার্স ফ্রন্টএন্ড"),
    WEB_APP("web_app", "ওয়েব অ্যাপ");

    companion object {
        fun fromKey(raw: String?): ProjectCategory {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == clean || it.name.equals(clean, ignoreCase = true) }
                ?: when {
                    clean.contains("game") || clean.contains("গেম") -> GAME
                    clean.contains("landing") || clean.contains("ল্যান্ডিং") -> LANDING_PAGE
                    clean.contains("portfolio") || clean.contains("পোর্টফোলিও") -> PORTFOLIO
                    clean.contains("dashboard") || clean.contains("ড্যাশবোর্ড") -> DASHBOARD
                    clean.contains("calc") || clean.contains("ক্যালকুলেটর") -> CALCULATOR
                    clean.contains("shop") || clean.contains("ecom") || clean.contains("store") -> ECOMMERCE
                    clean.contains("app") || clean.contains("অ্যাপ") -> WEB_APP
                    else -> WEBSITE
                }
        }
    }
}

data class PlannedFileSpec(
    val relativePath: String,
    val purpose: String,
    val isAsset: Boolean = relativePath.startsWith("assets/")
)

data class ProjectPlan(
    val projectName: String,
    val slug: String,
    val category: ProjectCategory,
    val objective: String,
    val designStyle: String,
    val colorPalette: List<String> = emptyList(),
    val sections: List<String> = emptyList(),
    val interactiveFeatures: List<String> = emptyList(),
    val responsiveNotes: String = "Mobile-first responsive layout",
    val isSelfContained: Boolean = false,
    val files: List<PlannedFileSpec> = emptyList(),
    val unsupportedNativeRequest: Boolean = false,
    val limitationReason: String? = null
)

data class ValidationIssue(
    val severity: Severity,
    val filePath: String,
    val message: String
) {
    enum class Severity { ERROR, WARNING }

    fun toJson(): JSONObject = JSONObject()
        .put("severity", severity.name)
        .put("filePath", filePath)
        .put("message", message)

    companion object {
        fun fromJson(obj: JSONObject): ValidationIssue = ValidationIssue(
            severity = if (obj.optString("severity").equals("ERROR", true)) Severity.ERROR else Severity.WARNING,
            filePath = obj.optString("filePath"),
            message = obj.optString("message")
        )
    }
}

data class CreativeProject(
    val id: String,
    val name: String,
    val slug: String,
    val prompt: String,
    val category: ProjectCategory,
    val objective: String,
    val designStyle: String,
    val planSummary: String,
    val isSelfContained: Boolean,
    val projectDirPath: String,
    val entryFile: String = "index.html",
    val bundleFilePath: String? = null,
    val files: List<ProjectFile> = emptyList(),
    val validationIssues: List<ValidationIssue> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val modificationCount: Int = 0
) {
    val hasErrors: Boolean
        get() = validationIssues.any { it.severity == ValidationIssue.Severity.ERROR }

    val totalSizeBytes: Int
        get() = files.sumOf { it.sizeBytes }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("slug", slug)
        .put("prompt", prompt)
        .put("category", category.key)
        .put("objective", objective)
        .put("designStyle", designStyle)
        .put("planSummary", planSummary)
        .put("isSelfContained", isSelfContained)
        .put("projectDirPath", projectDirPath)
        .put("entryFile", entryFile)
        .apply {
            if (!bundleFilePath.isNullOrBlank()) put("bundleFilePath", bundleFilePath)
            put("createdAtMs", createdAtMs)
            put("updatedAtMs", updatedAtMs)
            put("modificationCount", modificationCount)
            put("files", JSONArray().apply { files.forEach { put(it.toJson()) } })
            put("validationIssues", JSONArray().apply { validationIssues.forEach { put(it.toJson()) } })
        }

    companion object {
        fun fromJson(obj: JSONObject, fileContents: Map<String, String> = emptyMap()): CreativeProject {
            val filesArr = obj.optJSONArray("files") ?: JSONArray()
            val files = buildList {
                for (i in 0 until filesArr.length()) {
                    val fo = filesArr.optJSONObject(i) ?: continue
                    val p = fo.optString("relativePath")
                    add(ProjectFile.fromJson(fo, content = fileContents[p].orEmpty()))
                }
            }
            val issuesArr = obj.optJSONArray("validationIssues") ?: JSONArray()
            val issues = buildList {
                for (i in 0 until issuesArr.length()) {
                    issuesArr.optJSONObject(i)?.let { add(ValidationIssue.fromJson(it)) }
                }
            }
            return CreativeProject(
                id = obj.optString("id"),
                name = obj.optString("name"),
                slug = obj.optString("slug"),
                prompt = obj.optString("prompt"),
                category = ProjectCategory.fromKey(obj.optString("category")),
                objective = obj.optString("objective"),
                designStyle = obj.optString("designStyle"),
                planSummary = obj.optString("planSummary"),
                isSelfContained = obj.optBoolean("isSelfContained", false),
                projectDirPath = obj.optString("projectDirPath"),
                entryFile = obj.optString("entryFile", "index.html"),
                bundleFilePath = obj.optString("bundleFilePath").takeIf { it.isNotBlank() },
                files = files,
                validationIssues = issues,
                createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis()),
                modificationCount = obj.optInt("modificationCount", 0)
            )
        }
    }
}
