package com.anas.ai.creative.engine

import com.anas.ai.creative.models.ProjectFile
import com.anas.ai.creative.models.ProjectFileLanguage
import com.anas.ai.creative.models.ValidationIssue
import com.anas.ai.creative.storage.CreativeProjectStorage

/**
 * জেনারেট হওয়া HTML/CSS/JS/SVG ফাইলগুলোর কাঠামো, রেফারেন্স, পাথ নিরাপত্তা ও সিক্রেট লিক যাচাই করে।
 */
object CodeValidator {

    private val SECRET_PATTERNS = listOf(
        Regex("AIza[0-9A-Za-z\\-_]{30,}"),
        Regex("x-goog-api-key", RegexOption.IGNORE_CASE),
        Regex("generativelanguage\\.googleapis\\.com", RegexOption.IGNORE_CASE)
    )

    private val LOCAL_REF_REGEX = Regex(
        """(?:href|src)\s*=\s*["']([^"'#?:]+)["']""",
        RegexOption.IGNORE_CASE
    )

    fun validate(files: List<ProjectFile>, entryFile: String = "index.html"): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()

        if (files.isEmpty()) {
            issues += ValidationIssue(ValidationIssue.Severity.ERROR, entryFile, "কোনো ফাইল তৈরি হয়নি।")
            return issues
        }

        val entry = files.firstOrNull { it.relativePath.equals(entryFile, ignoreCase = true) }
        if (entry == null) {
            issues += ValidationIssue(ValidationIssue.Severity.ERROR, entryFile, "মূল এন্ট্রি ফাইল ($entryFile) অনুপস্থিত।")
        }

        val fileMap = files.associateBy { it.relativePath.lowercase().removePrefix("./") }

        for (file in files) {
            // পাথ ট্রাভার্সাল গার্ড
            if (CreativeProjectStorage.normalizeRelativePath(file.relativePath) == null) {
                issues += ValidationIssue(ValidationIssue.Severity.ERROR, file.relativePath, "অনিরাপদ ফাইল পাথ ধরা পড়েছে।")
                continue
            }

            if (file.content.isBlank()) {
                issues += ValidationIssue(ValidationIssue.Severity.ERROR, file.relativePath, "ফাইলটি সম্পূর্ণ খালি।")
                continue
            }

            // সিক্রেট/API কী লিক চেক
            for (pat in SECRET_PATTERNS) {
                if (pat.containsMatchIn(file.content)) {
                    issues += ValidationIssue(
                        ValidationIssue.Severity.ERROR,
                        file.relativePath,
                        "নিরাপত্তা সতর্কতা: জেনারেটেড কোডে সংবেদনশীল API কী/এন্ডপয়েন্ট পাওয়া গেছে।"
                    )
                    break
                }
            }

            when (file.language) {
                ProjectFileLanguage.HTML -> validateHtml(file, fileMap, issues)
                ProjectFileLanguage.CSS -> validateCss(file, issues)
                ProjectFileLanguage.JAVASCRIPT -> validateJs(file, issues)
                ProjectFileLanguage.SVG -> validateSvg(file, issues)
                else -> {}
            }
        }

        return issues
    }

    private fun validateHtml(
        file: ProjectFile,
        fileMap: Map<String, ProjectFile>,
        issues: MutableList<ValidationIssue>
    ) {
        val c = file.content
        val lower = c.lowercase()
        if (!lower.contains("<html")) {
            issues += ValidationIssue(ValidationIssue.Severity.WARNING, file.relativePath, "<html> ট্যাগ পাওয়া যায়নি।")
        }
        if (!lower.contains("<body")) {
            issues += ValidationIssue(ValidationIssue.Severity.ERROR, file.relativePath, "<body> ট্যাগ অনুপস্থিত — পেজ ঠিকমতো রেন্ডার হবে না।")
        }
        if (!lower.contains("viewport")) {
            issues += ValidationIssue(ValidationIssue.Severity.WARNING, file.relativePath, "মোবাইল রেসপনসিভনেসের জন্য viewport meta ট্যাগ অনুপস্থিত।")
        }
        if (!lower.contains("<!doctype")) {
            issues += ValidationIssue(ValidationIssue.Severity.WARNING, file.relativePath, "<!DOCTYPE html> ডিক্লারেশন অনুপস্থিত।")
        }

        // স্থানীয় রেফারেন্স অস্তিত্ব ও পাথ ট্রাভার্সাল যাচাই
        for (mr in LOCAL_REF_REGEX.findAll(c)) {
            val rawRef = mr.groupValues[1].trim()
            if (rawRef.isEmpty() || rawRef.startsWith("data:") || rawRef.startsWith("//") || rawRef.startsWith("mailto:") || rawRef.startsWith("tel:")) {
                continue
            }
            if (rawRef.contains("..")) {
                issues += ValidationIssue(ValidationIssue.Severity.ERROR, file.relativePath, "অনিরাপদ আপেক্ষিক পাথ পাওয়া গেছে: $rawRef")
                continue
            }
            val normalized = rawRef.removePrefix("./").lowercase()
            if (!fileMap.containsKey(normalized)) {
                issues += ValidationIssue(
                    ValidationIssue.Severity.WARNING,
                    file.relativePath,
                    "রেফারেন্স করা স্থানীয় ফাইলটি খুঁজে পাওয়া যায়নি: $rawRef"
                )
            }
        }
    }

    private fun validateCss(file: ProjectFile, issues: MutableList<ValidationIssue>) {
        val balance = countBraceBalanceOutsideQuotes(file.content)
        if (balance != 0) {
            issues += ValidationIssue(
                ValidationIssue.Severity.WARNING,
                file.relativePath,
                "CSS ব্র্যাকেট ({ }) অসম অবস্থায় আছে (পার্থক্য: $balance)।"
            )
        }
    }

    private fun validateJs(file: ProjectFile, issues: MutableList<ValidationIssue>) {
        val content = file.content
        if (content.contains("```")) {
            issues += ValidationIssue(ValidationIssue.Severity.WARNING, file.relativePath, "JS কোডের ভেতরে markdown fence রয়ে গেছে।")
        }
        val braceDiff = countBraceBalanceOutsideQuotes(content)
        if (braceDiff != 0) {
            issues += ValidationIssue(
                ValidationIssue.Severity.WARNING,
                file.relativePath,
                "JavaScript কোডে ব্র্যাকেট ({ }) অসামঞ্জস্যপূর্ণ (পার্থক্য: $braceDiff)।"
            )
        }
    }

    private fun validateSvg(file: ProjectFile, issues: MutableList<ValidationIssue>) {
        val lower = file.content.lowercase()
        if (!lower.contains("<svg") || !lower.contains("</svg>")) {
            issues += ValidationIssue(ValidationIssue.Severity.WARNING, file.relativePath, "SVG ট্যাগ অসম্পূর্ণ।")
        }
    }

    internal fun countBraceBalanceOutsideQuotes(code: String): Int {
        var balance = 0
        var inSingle = false
        var inDouble = false
        var inTemplate = false
        var inLineComment = false
        var inBlockComment = false
        var i = 0
        while (i < code.length) {
            val ch = code[i]
            val next = if (i + 1 < code.length) code[i + 1] else '\u0000'

            if (inLineComment) {
                if (ch == '\n') inLineComment = false
                i++; continue
            }
            if (inBlockComment) {
                if (ch == '*' && next == '/') { inBlockComment = false; i += 2 } else i++
                continue
            }
            if (inSingle) {
                if (ch == '\\') i += 2 else { if (ch == '\'') inSingle = false; i++ }
                continue
            }
            if (inDouble) {
                if (ch == '\\') i += 2 else { if (ch == '"') inDouble = false; i++ }
                continue
            }
            if (inTemplate) {
                if (ch == '\\') i += 2 else { if (ch == '`') inTemplate = false; i++ }
                continue
            }

            if (ch == '/' && next == '/') { inLineComment = true; i += 2; continue }
            if (ch == '/' && next == '*') { inBlockComment = true; i += 2; continue }
            if (ch == '\'') { inSingle = true; i++; continue }
            if (ch == '"') { inDouble = true; i++; continue }
            if (ch == '`') { inTemplate = true; i++; continue }

            if (ch == '{') balance++
            else if (ch == '}') balance--
            i++
        }
        return balance
    }
}
