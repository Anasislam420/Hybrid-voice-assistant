package com.anas.ai.creative.engine

import com.anas.ai.creative.models.CreativeProject
import com.anas.ai.creative.models.PlannedFileSpec
import com.anas.ai.creative.models.ProjectCategory
import com.anas.ai.creative.models.ProjectPlan
import com.anas.ai.creative.storage.CreativeProjectStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * ব্যবহারকারীর স্বাভাবিক বাংলা/ইংরেজি নির্দেশনা বিশ্লেষণ করে বাস্তব প্রজেক্ট আর্কিটেকচার প্ল্যান তৈরি করে।
 * বিদ্যমান ANAS AI Gemini API কী ও শেয়ার্ড OkHttpClient পুনঃব্যবহার করে (কোনো অতিরিক্ত কী নেই)।
 */
class ProjectPlanner(
    baseHttp: OkHttpClient,
    private val apiKeyProvider: () -> String?
) {
    private val http: OkHttpClient = baseHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    data class ModificationPlan(
        val summaryBn: String,
        val filesToUpdate: List<String>,
        val instructionsByFile: Map<String, String>
    )

    suspend fun planProject(userPrompt: String): Result<ProjectPlan> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API কী সেট করা নেই। আগে সেটিংস থেকে API কী দিন।"))
        }

        val systemInstruction = """
You are the Lead Software Architect of ANAS AI Creative Studio.
Analyze the user's project request (Bengali or English) and return a STRICT JSON plan for a real, runnable browser-based project (HTML5, CSS3, JavaScript, Canvas API, SVG, CSS Animations, Web Audio API, localStorage).

CRITICAL HONESTY RULE:
If the user explicitly asks for something that requires a native Android APK, iOS native app, kernel driver, system Bluetooth/root daemon, or a real backend database server (PHP/MySQL/Node/PostgreSQL server), set "unsupportedNativeRequest": true and explain clearly in Bengali in "limitationReason" why a browser HTML/CSS/JS project cannot provide that full native runtime.

For all valid web/HTML5/game/dashboard/calculator/portfolio/landing-page/e-commerce-frontend projects:
- Choose appropriate category: website | landing_page | game | portfolio | dashboard | calculator | ecommerce | web_app
- Keep file list focused and clean:
  - For simple single tools/calculators: set "isSelfContained": true and list only ["index.html"]
  - For standard websites/landing pages/portfolios/dashboards/e-commerce: ["index.html", "style.css", "script.js"]
  - For HTML5 games with custom graphics: ["index.html", "style.css", "script.js"] (optionally include 1 lightweight SVG asset under "assets/icon.svg" only if helpful)
- Do NOT use external paid APIs or heavy frameworks. Prefer lightweight vanilla HTML5/CSS3/JS so projects work offline.
- Make reasonable, tasteful, project-specific design choices (never generic repetitive templates).

Return ONLY valid JSON with this exact schema:
{
  "projectName": "Human-readable name",
  "slug": "AsciiFolderName",
  "category": "website|landing_page|game|portfolio|dashboard|calculator|ecommerce|web_app",
  "objective": "Concise project objective in Bengali",
  "designStyle": "Specific visual style description",
  "colorPalette": ["#hex1", "#hex2", "#hex3"],
  "sections": ["section 1", "section 2"],
  "interactiveFeatures": ["feature 1", "feature 2"],
  "responsiveNotes": "Mobile-first responsive approach",
  "isSelfContained": false,
  "unsupportedNativeRequest": false,
  "limitationReason": "",
  "files": [
    {"relativePath": "index.html", "purpose": "...", "isAsset": false},
    {"relativePath": "style.css", "purpose": "...", "isAsset": false},
    {"relativePath": "script.js", "purpose": "...", "isAsset": false}
  ]
}
        """.trimIndent()

        val payload = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", "User request:\n$userPrompt")))
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.4)
                    .put("maxOutputTokens", 2048)
                    .put("responseMimeType", "application/json")
            )

        val responseText = executeGenerateContent(apiKey, payload)
            ?: return@withContext Result.failure(IllegalStateException("Gemini প্ল্যানিং সার্ভার থেকে উত্তর পাওয়া যায়নি। ইন্টারনেট সংযোগ যাচাই করুন।"))

        val jsonObj = parseFirstJsonObject(responseText)
            ?: return@withContext Result.failure(IllegalStateException("AI থেকে বৈধ JSON প্রজেক্ট প্ল্যান পাওয়া যায়নি।"))

        val projectName = jsonObj.optString("projectName").trim().ifBlank { "Creative Project" }
        val slug = CreativeProjectStorage.sanitizeSlug(jsonObj.optString("slug").ifBlank { projectName })
        val category = ProjectCategory.fromKey(jsonObj.optString("category"))
        val unsupported = jsonObj.optBoolean("unsupportedNativeRequest", false)
        val limitation = jsonObj.optString("limitationReason").trim().takeIf { it.isNotBlank() }

        val palette = jsonArrayToStrings(jsonObj.optJSONArray("colorPalette"))
        val sections = jsonArrayToStrings(jsonObj.optJSONArray("sections"))
        val features = jsonArrayToStrings(jsonObj.optJSONArray("interactiveFeatures"))
        val selfContained = jsonObj.optBoolean("isSelfContained", false)

        val filesArr = jsonObj.optJSONArray("files")
        val plannedFiles = mutableListOf<PlannedFileSpec>()
        if (filesArr != null) {
            for (i in 0 until filesArr.length()) {
                val f = filesArr.optJSONObject(i) ?: continue
                val safeRel = CreativeProjectStorage.normalizeRelativePath(f.optString("relativePath")) ?: continue
                if (plannedFiles.none { it.relativePath.equals(safeRel, ignoreCase = true) }) {
                    plannedFiles += PlannedFileSpec(
                        relativePath = safeRel,
                        purpose = f.optString("purpose").ifBlank { "Project file" },
                        isAsset = f.optBoolean("isAsset", safeRel.startsWith("assets/"))
                    )
                }
            }
        }

        if (plannedFiles.isEmpty()) {
            if (selfContained) {
                plannedFiles += PlannedFileSpec("index.html", "Self-contained complete HTML/CSS/JS application", false)
            } else {
                plannedFiles += PlannedFileSpec("index.html", "Semantic HTML5 structure and layout", false)
                plannedFiles += PlannedFileSpec("style.css", "Responsive styling, theme and animations", false)
                plannedFiles += PlannedFileSpec("script.js", "Interactive application logic", false)
            }
        } else if (plannedFiles.none { it.relativePath.equals("index.html", ignoreCase = true) }) {
            plannedFiles.add(0, PlannedFileSpec("index.html", "Main entry HTML5 document", false))
        }

        Result.success(
            ProjectPlan(
                projectName = projectName,
                slug = slug,
                category = category,
                objective = jsonObj.optString("objective").ifBlank { userPrompt },
                designStyle = jsonObj.optString("designStyle").ifBlank { "Modern polished responsive UI" },
                colorPalette = palette,
                sections = sections,
                interactiveFeatures = features,
                responsiveNotes = jsonObj.optString("responsiveNotes").ifBlank { "Mobile-first responsive layout" },
                isSelfContained = selfContained && plannedFiles.size == 1,
                files = plannedFiles,
                unsupportedNativeRequest = unsupported,
                limitationReason = limitation
            )
        )
    }

    /** বিদ্যমান প্রজেক্টে নির্দিষ্ট পরিবর্তনের জন্য কেবল কোন ফাইলগুলো আপডেট করতে হবে তা নির্ধারণ করে। */
    suspend fun planModification(project: CreativeProject, changeRequest: String): Result<ModificationPlan> =
        withContext(Dispatchers.IO) {
            val apiKey = apiKeyProvider()?.trim()
            if (apiKey.isNullOrBlank()) {
                return@withContext Result.failure(IllegalStateException("Gemini API কী সেট করা নেই।"))
            }

            val fileList = project.files.joinToString("\n") { "- ${it.relativePath} (${it.language.label}, ${it.lineCount} lines)" }
            val systemInstruction = """
You are modifying an existing web project inside ANAS AI Creative Studio.
Identify ONLY the minimal set of existing files that must be updated to satisfy the user's change request without breaking unrelated features.
Return ONLY valid JSON:
{
  "summaryBn": "Short Bengali summary of the change",
  "updates": [
    {"relativePath": "style.css", "instruction": "Exact change instruction for this file"}
  ]
}
            """.trimIndent()

            val payload = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "parts",
                                JSONArray().put(
                                    JSONObject().put(
                                        "text",
                                        "Project: ${project.name} (${project.category.key})\nExisting files:\n$fileList\n\nChange request:\n$changeRequest"
                                    )
                                )
                            )
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.25)
                        .put("maxOutputTokens", 1024)
                        .put("responseMimeType", "application/json")
                )

            val responseText = executeGenerateContent(apiKey, payload)
                ?: return@withContext Result.failure(IllegalStateException("পরিবর্তনের পরিকল্পনা তৈরি করা যায়নি।"))
            val obj = parseFirstJsonObject(responseText)
                ?: return@withContext Result.failure(IllegalStateException("AI থেকে বৈধ মডিফিকেশন প্ল্যান পাওয়া যায়নি।"))

            val existingLower = project.files.associateBy { it.relativePath.lowercase() }
            val filesToUpdate = mutableListOf<String>()
            val instructions = mutableMapOf<String, String>()
            val arr = obj.optJSONArray("updates")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val u = arr.optJSONObject(i) ?: continue
                    val match = existingLower[u.optString("relativePath").trim().lowercase()] ?: continue
                    filesToUpdate += match.relativePath
                    instructions[match.relativePath] = u.optString("instruction").ifBlank { changeRequest }
                }
            }
            if (filesToUpdate.isEmpty()) {
                val fallback = project.files.firstOrNull()?.relativePath ?: "index.html"
                filesToUpdate += fallback
                instructions[fallback] = changeRequest
            }

            Result.success(
                ModificationPlan(
                    summaryBn = obj.optString("summaryBn").ifBlank { "নির্বাচিত ফাইল আপডেট করছি" },
                    filesToUpdate = filesToUpdate,
                    instructionsByFile = instructions
                )
            )
        }

    private fun executeGenerateContent(apiKey: String, payload: JSONObject): String? {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$CODE_MODEL:generateContent"
        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                val parts = json.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: return null
                buildString {
                    for (i in 0 until parts.length()) {
                        val t = parts.optJSONObject(i)?.optString("text").orEmpty()
                        if (t.isNotEmpty()) append(t)
                    }
                }.takeIf { it.isNotBlank() }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
    }

    private fun parseFirstJsonObject(raw: String): JSONObject? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            JSONObject(cleaned)
        } catch (_: Throwable) {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                try { JSONObject(cleaned.substring(start, end + 1)) } catch (_: Throwable) { null }
            } else {
                null
            }
        }
    }

    companion object {
        /** Verified REST code-generation model matching MissionExecutor infrastructure. */
        const val CODE_MODEL = "gemini-2.5-flash"
    }
}
