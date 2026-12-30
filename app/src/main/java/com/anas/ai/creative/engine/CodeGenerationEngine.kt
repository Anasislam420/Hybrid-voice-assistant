package com.anas.ai.creative.engine

import com.anas.ai.creative.models.CreativeProject
import com.anas.ai.creative.models.PlannedFileSpec
import com.anas.ai.creative.models.ProjectFile
import com.anas.ai.creative.models.ProjectFileLanguage
import com.anas.ai.creative.models.ProjectPlan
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
 * Gemini REST API (`gemini-2.5-flash`) ব্যবহার করে প্রকৃত, সম্পূর্ণ ও রান-যোগ্য
 * HTML5 / CSS3 / JavaScript / SVG সোর্স ফাইল তৈরি ও লক্ষ্যভিত্তিক আপডেট করে।
 */
class CodeGenerationEngine(
    baseHttp: OkHttpClient,
    private val apiKeyProvider: () -> String?
) {
    private val http: OkHttpClient = baseHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun generateFile(
        userPrompt: String,
        plan: ProjectPlan,
        targetFile: PlannedFileSpec,
        alreadyGeneratedFiles: List<ProjectFile>
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API কী সেট করা নেই।"))
        }

        val lang = ProjectFileLanguage.fromPath(targetFile.relativePath)
        val systemInstruction = buildFileSystemPrompt(lang, plan)

        val contextBlock = buildString {
            append("Original User Request:\n").append(userPrompt).append("\n\n")
            append("Project Plan:\n")
            append("- Name: ").append(plan.projectName).append("\n")
            append("- Category: ").append(plan.category.key).append("\n")
            append("- Objective: ").append(plan.objective).append("\n")
            append("- Design Style: ").append(plan.designStyle).append("\n")
            if (plan.colorPalette.isNotEmpty()) {
                append("- Color Palette: ").append(plan.colorPalette.joinToString(", ")).append("\n")
            }
            if (plan.sections.isNotEmpty()) {
                append("- Sections: ").append(plan.sections.joinToString(", ")).append("\n")
            }
            if (plan.interactiveFeatures.isNotEmpty()) {
                append("- Interactive Features: ").append(plan.interactiveFeatures.joinToString(", ")).append("\n")
            }
            append("- All Project Files: ").append(plan.files.joinToString(", ") { it.relativePath }).append("\n")
            append("- Self-contained single HTML: ").append(plan.isSelfContained).append("\n\n")

            if (alreadyGeneratedFiles.isNotEmpty()) {
                append("Already generated files (KEEP ALL IDs, classes, filenames, and JS selectors 100% consistent!):\n")
                for (gf in alreadyGeneratedFiles) {
                    val snippet = gf.content.take(MAX_CONTEXT_CHARS_PER_FILE)
                    append("\n--- BEGIN ").append(gf.relativePath).append(" ---\n")
                    append(snippet)
                    if (gf.content.length > MAX_CONTEXT_CHARS_PER_FILE) append("\n/* ...truncated for context... */")
                    append("\n--- END ").append(gf.relativePath).append(" ---\n")
                }
            }

            append("\nNOW GENERATE THE COMPLETE, FULL, PRODUCTION-QUALITY SOURCE CODE FOR: ")
            append(targetFile.relativePath)
            append("\nPurpose: ").append(targetFile.purpose)
            append("\nReturn ONLY raw file source code. Do NOT include explanations or markdown fences.")
        }

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", contextBlock)))
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", if (lang == ProjectFileLanguage.JAVASCRIPT) 0.35 else 0.55)
                    .put("maxOutputTokens", 12288)
            )

        val raw = callGemini(apiKey, payload)
            ?: return@withContext Result.failure(IllegalStateException("${targetFile.relativePath} তৈরিতে Gemini API ব্যর্থ হয়েছে।"))

        val cleaned = stripCodeFences(raw)
        if (cleaned.isBlank()) {
            return@withContext Result.failure(IllegalStateException("${targetFile.relativePath}-এর জন্য খালি কোড এসেছে।"))
        }
        Result.success(cleaned)
    }

    /** বিদ্যমান একটি নির্দিষ্ট ফাইলকে কেবল প্রয়োজনীয় পরিবর্তনসহ আপডেট করে। */
    suspend fun modifyFile(
        project: CreativeProject,
        fileToUpdate: ProjectFile,
        specificInstruction: String,
        fullUserChangeRequest: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim()
        if (apiKey.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API কী সেট করা নেই।"))
        }

        val systemInstruction = """
You are updating a single existing source file (${fileToUpdate.relativePath}) inside a working web project.
RULES:
1. Apply the requested change cleanly and accurately.
2. Preserve ALL unrelated existing HTML structure, IDs, CSS styles, and JS functionality.
3. Never insert API keys, external tracking scripts, or placeholder comments like "// rest of code unchanged".
4. Output the COMPLETE updated file source code ONLY — no explanations, no markdown code fences.
        """.trimIndent()

        val otherFiles = project.files.filter { it.relativePath != fileToUpdate.relativePath }
        val userText = buildString {
            append("Project: ").append(project.name).append(" (").append(project.category.key).append(")\n")
            append("Overall User Request: ").append(fullUserChangeRequest).append("\n")
            append("Specific Update for ").append(fileToUpdate.relativePath).append(": ").append(specificInstruction).append("\n\n")
            if (otherFiles.isNotEmpty()) {
                append("Reference context from other project files:\n")
                for (of in otherFiles.take(3)) {
                    append("\n--- ").append(of.relativePath).append(" ---\n")
                    append(of.content.take(4000))
                }
            }
            append("\n\nCURRENT CONTENT OF ").append(fileToUpdate.relativePath).append(":\n")
            append(fileToUpdate.content)
            append("\n\nOutput the COMPLETE updated ").append(fileToUpdate.relativePath).append(" file:")
        }

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userText)))
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.3)
                    .put("maxOutputTokens", 12288)
            )

        val raw = callGemini(apiKey, payload)
            ?: return@withContext Result.failure(IllegalStateException("${fileToUpdate.relativePath} আপডেট ব্যর্থ হয়েছে।"))

        val cleaned = stripCodeFences(raw)
        if (cleaned.isBlank()) {
            return@withContext Result.failure(IllegalStateException("${fileToUpdate.relativePath}-এর আপডেটেড কোড খালি এসেছে।"))
        }
        Result.success(cleaned)
    }

    private fun buildFileSystemPrompt(lang: ProjectFileLanguage, plan: ProjectPlan): String {
        val base = """
You are a Senior Frontend Developer & Motion UI Designer inside ANAS AI Creative Studio.
Generate complete, functional, visually impressive, mobile-first responsive source code tailored specifically to the user's request.
SECURITY & QUALITY RULES:
- NEVER include any API key, secret token, or external Gemini API call in generated code.
- NEVER use unsafe eval(), document.write(), or Android native JS bridge calls.
- Avoid unnecessary external CDN libraries (prefer vanilla HTML5/CSS3/JS, Canvas API, SVG, CSS animations, Web Audio API, localStorage).
- Use system font stacks cleanly so it renders great offline on Android mobile browsers.
- Write clean, readable, well-indented, COMPLETE code with zero TODO stubs or "// add more here" placeholders.
- Output ONLY the raw file content (NO markdown fences, NO commentary before or after).
        """.trimIndent()

        return when (lang) {
            ProjectFileLanguage.HTML -> base + "\n" + if (plan.isSelfContained) {
                "Create a complete self-contained HTML5 document including <!DOCTYPE html>, viewport meta tag, full <style>, rich semantic sections/canvas, and full working inline <script>."
            } else {
                "Create a complete semantic HTML5 document including <!DOCTYPE html>, <meta charset=\"UTF-8\">, <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">, proper relative <link rel=\"stylesheet\" href=\"style.css\"> and <script src=\"script.js\" defer></script> (matching the exact planned filenames). Use clear IDs and classes so CSS and JS bind reliably."
            }
            ProjectFileLanguage.CSS -> base + "\n" +
                "Create rich, modern, mobile-first CSS3 with CSS custom properties (:root), smooth transitions/animations, tasteful gradients/glass effects where fitting, clean typography, hover/active states, and @media breakpoints matching EVERY class/ID used in index.html."
            ProjectFileLanguage.JAVASCRIPT -> base + "\n" +
                "Create complete, bug-free vanilla JavaScript wrapped cleanly in DOMContentLoaded (or safe immediate init if deferred). Match EVERY DOM ID/class in index.html. Include real interactivity (for games: complete playable loop, touch + keyboard controls, score/restart, collision detection, smooth requestAnimationFrame; for apps/sites: working filters/modals/cart/calculator/storage as appropriate)."
            ProjectFileLanguage.SVG -> base + "\n" +
                "Create a clean, crisp, lightweight standalone SVG with proper xmlns=\"http://www.w3.org/2000/svg\" and viewBox."
            else -> base
        }
    }

    private fun callGemini(apiKey: String, payload: JSONObject): String? {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${ProjectPlanner.CODE_MODEL}:generateContent"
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

    companion object {
        private const val MAX_CONTEXT_CHARS_PER_FILE = 14_000

        /** AI উত্তরে ভুলে markdown ```html / ```css / ```js fence এলে তা পরিষ্কার করে। */
        fun stripCodeFences(raw: String): String {
            var s = raw.trim()
            val fenceRegex = Regex("^```[a-zA-Z0-9_-]*\\s*\\n([\\s\\S]*?)\\n```\\s*$")
            val match = fenceRegex.find(s)
            if (match != null) {
                s = match.groupValues[1].trim()
            } else {
                if (s.startsWith("```")) {
                    val nl = s.indexOf('\n')
                    if (nl >= 0) s = s.substring(nl + 1)
                }
                if (s.endsWith("```")) {
                    s = s.substring(0, s.length - 3)
                }
            }
            return s.trim()
        }
    }
}
