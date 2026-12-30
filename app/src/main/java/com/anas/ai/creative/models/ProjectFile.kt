package com.anas.ai.creative.models

import org.json.JSONObject

enum class FileGenerationStatus(val badgeText: String) {
    WAITING("WAITING"),
    GENERATING("GENERATING"),
    VALIDATING("VALIDATING"),
    READY("READY"),
    FAILED("FAILED");

    companion object {
        fun fromName(name: String?): FileGenerationStatus =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: WAITING
    }
}

enum class ProjectFileLanguage(val label: String, val mimeType: String) {
    HTML("HTML", "text/html"),
    CSS("CSS", "text/css"),
    JAVASCRIPT("JS", "application/javascript"),
    SVG("SVG", "image/svg+xml"),
    JSON("JSON", "application/json"),
    OTHER("TEXT", "text/plain");

    companion object {
        fun fromPath(path: String): ProjectFileLanguage {
            val lower = path.lowercase()
            return when {
                lower.endsWith(".html") || lower.endsWith(".htm") -> HTML
                lower.endsWith(".css") -> CSS
                lower.endsWith(".js") || lower.endsWith(".mjs") -> JAVASCRIPT
                lower.endsWith(".svg") -> SVG
                lower.endsWith(".json") -> JSON
                else -> OTHER
            }
        }
    }
}

data class ProjectFile(
    val relativePath: String,
    val language: ProjectFileLanguage = ProjectFileLanguage.fromPath(relativePath),
    val content: String = "",
    val status: FileGenerationStatus = FileGenerationStatus.WAITING,
    val isAsset: Boolean = relativePath.startsWith("assets/"),
    val errorMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val fileName: String get() = relativePath.substringAfterLast('/')
    val lineCount: Int get() = if (content.isEmpty()) 0 else content.count { it == '\n' } + 1
    val sizeBytes: Int get() = content.toByteArray(Charsets.UTF_8).size

    fun toJson(): JSONObject = JSONObject()
        .put("relativePath", relativePath)
        .put("language", language.name)
        .put("status", status.name)
        .put("isAsset", isAsset)
        .put("updatedAtMs", updatedAtMs)
        .apply {
            if (!errorMessage.isNullOrBlank()) put("errorMessage", errorMessage)
        }

    companion object {
        fun fromJson(obj: JSONObject, content: String = ""): ProjectFile {
            val path = obj.optString("relativePath").trim()
            return ProjectFile(
                relativePath = path,
                language = ProjectFileLanguage.entries.firstOrNull {
                    it.name.equals(obj.optString("language"), ignoreCase = true)
                } ?: ProjectFileLanguage.fromPath(path),
                content = content,
                status = FileGenerationStatus.fromName(obj.optString("status")),
                isAsset = obj.optBoolean("isAsset", path.startsWith("assets/")),
                errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() },
                updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
            )
        }
    }
}
