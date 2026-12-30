package com.anas.ai.creative.engine

import android.content.Context
import com.anas.ai.core.AssistantEngine
import com.anas.ai.creative.browser.CreativeBrowserLauncher
import com.anas.ai.creative.models.CreativeProject
import com.anas.ai.creative.models.FileGenerationStatus
import com.anas.ai.creative.models.GenerationState
import com.anas.ai.creative.models.ProjectFile
import com.anas.ai.creative.models.ProjectFileLanguage
import com.anas.ai.creative.models.ProjectPlan
import com.anas.ai.creative.models.StudioProgress
import com.anas.ai.creative.storage.CreativeProjectStorage
import com.anas.ai.creative.voice.CreativeVoiceAnnouncer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID

/**
 * ANAS AI Creative Studio-এর কেন্দ্রীয় অর্কেস্ট্রেটর (Application-স্কোপে থাকে,
 * তাই স্ক্রিন রোটেশন বা সাময়িক UI পুনর্গঠনেও জেনারেশন নির্বিঘ্নে চলতে থাকে)।
 */
class CreativeStudioEngine(
    private val appContext: Context,
    private val assistantEngineProvider: () -> AssistantEngine?
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val storage = CreativeProjectStorage(appContext)
    val voiceAnnouncer = CreativeVoiceAnnouncer(assistantEngineProvider)
    val browserLauncher = CreativeBrowserLauncher(appContext, storage)

    private val planner by lazy {
        val engine = assistantEngineProvider()
            ?: throw IllegalStateException("AssistantEngine এখনো প্রস্তুত নয়।")
        ProjectPlanner(engine.http) { engine.store.apiKey }
    }

    private val generator by lazy {
        val engine = assistantEngineProvider()
            ?: throw IllegalStateException("AssistantEngine এখনো প্রস্তুত নয়।")
        CodeGenerationEngine(engine.http) { engine.store.apiKey }
    }

    private val _progress = MutableStateFlow(StudioProgress())
    val progress: StateFlow<StudioProgress> = _progress.asStateFlow()

    private val _currentProject = MutableStateFlow<CreativeProject?>(null)
    val currentProject: StateFlow<CreativeProject?> = _currentProject.asStateFlow()

    private val _activeFiles = MutableStateFlow<List<ProjectFile>>(emptyList())
    val activeFiles: StateFlow<List<ProjectFile>> = _activeFiles.asStateFlow()

    private val _projectHistory = MutableStateFlow<List<CreativeProject>>(emptyList())
    val projectHistory: StateFlow<List<CreativeProject>> = _projectHistory.asStateFlow()

    private val _selectedFilePath = MutableStateFlow<String?>(null)
    val selectedFilePath: StateFlow<String?> = _selectedFilePath.asStateFlow()

    private val _autoOpenBrowser = MutableStateFlow(true)
    val autoOpenBrowser: StateFlow<Boolean> = _autoOpenBrowser.asStateFlow()

    @Volatile private var activeJob: Job? = null
    @Volatile private var paused: Boolean = false
    @Volatile private var lastPrompt: String? = null

    init {
        refreshHistory()
    }

    fun setAutoOpenBrowser(enabled: Boolean) {
        _autoOpenBrowser.value = enabled
    }

    fun refreshHistory() {
        scope.launch {
            _projectHistory.value = storage.listProjects()
        }
    }

    fun selectFile(relativePath: String) {
        _selectedFilePath.value = relativePath
    }

    fun loadProject(project: CreativeProject) {
        val dir = File(project.projectDirPath)
        val reloaded = storage.loadProjectFromDir(dir) ?: project
        _currentProject.value = reloaded
        _activeFiles.value = reloaded.files
        _selectedFilePath.value = reloaded.files.firstOrNull()?.relativePath
        _progress.value = StudioProgress(
            state = GenerationState.PROJECT_READY,
            progressPercent = 100,
            statusDetail = "${reloaded.name} লোড করা হয়েছে (${reloaded.files.size}টি ফাইল)।",
            completedSteps = reloaded.files.size,
            totalSteps = reloaded.files.size
        )
    }

    fun deleteProject(project: CreativeProject): Boolean {
        val ok = storage.deleteProject(project)
        if (ok) {
            if (_currentProject.value?.id == project.id) {
                _currentProject.value = null
                _activeFiles.value = emptyList()
                _selectedFilePath.value = null
                _progress.value = StudioProgress()
            }
            refreshHistory()
        }
        return ok
    }

    fun pauseOrResume() {
        if (activeJob?.isActive != true) return
        paused = !paused
        _progress.value = _progress.value.copy(
            isPaused = paused,
            statusDetail = if (paused) "কাজ সাময়িকভাবে বিরতিতে আছে…" else "কাজ পুনরায় চলছে…"
        )
    }

    fun cancelGeneration() {
        paused = false
        val job = activeJob
        activeJob = null
        job?.cancel()
        voiceAnnouncer.announceState(GenerationState.CANCELLED)
        _progress.value = _progress.value.copy(
            state = GenerationState.CANCELLED,
            isPaused = false,
            statusDetail = "ব্যবহারকারীর নির্দেশে জেনারেশন বাতিল করা হয়েছে।"
        )
    }

    fun retryLastPrompt() {
        val prompt = lastPrompt ?: return
        startProjectGeneration(prompt)
    }

    /** নতুন প্রজেক্ট তৈরির সম্পূর্ণ ১৩-ধাপের বাস্তব পাইপলাইন চালু করে। */
    fun startProjectGeneration(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty()) return
        lastPrompt = prompt
        paused = false
        activeJob?.cancel()
        voiceAnnouncer.resetForNewRun()

        val apiKey = assistantEngineProvider()?.store?.apiKey
        if (apiKey.isNullOrBlank()) {
            _progress.value = StudioProgress(
                state = GenerationState.FAILED,
                progressPercent = 0,
                statusDetail = "Gemini API কী পাওয়া যায়নি।",
                errorMessage = "আগে ANAS AI সেটিংস থেকে আপনার Gemini API কী কনফিগার করুন।"
            )
            return
        }

        activeJob = scope.launch {
            var projectDir: File? = null
            var projectObj: CreativeProject? = null
            try {
                // ধাপ ১: নির্দেশনা বোঝা
                updateProgress(GenerationState.UNDERSTANDING_REQUEST, 5, "আপনার নির্দেশনা বিশ্লেষণ করছি…")
                waitIfPaused()

                // ধাপ ২: আর্কিটেকচার প্ল্যানিং (টাইমআউটসহ)
                updateProgress(GenerationState.PLANNING_PROJECT, 12, "প্রজেক্টের কাঠামো ও প্রয়োজনীয় ফাইল নির্ধারণ করছি…")
                val planResult = withTimeout(70_000L) { planner.planProject(prompt) }
                val plan = planResult.getOrElse { err ->
                    failRun(err.message ?: "প্রজেক্ট প্ল্যান তৈরি করা যায়নি।")
                    return@launch
                }

                // নেটিভ অ্যান্ড্রয়েড/সার্ভার সীমাবদ্ধতা সৎভাবে জানানো
                if (plan.unsupportedNativeRequest) {
                    val reason = plan.limitationReason
                        ?: "এই অনুরোধটি পূর্ণাঙ্গ নেটিভ অ্যান্ড্রয়েড বা সার্ভার রানটাইম দাবি করে, যা শুধু HTML/CSS/JS ফাইলে সম্ভব নয়।"
                    _progress.value = StudioProgress(
                        state = GenerationState.FAILED,
                        progressPercent = 100,
                        statusDetail = "প্ল্যাটফর্ম সীমাবদ্ধতা",
                        errorMessage = reason
                    )
                    voiceAnnouncer.announceState(GenerationState.FAILED, reason)
                    return@launch
                }

                waitIfPaused()

                // ইউনিক প্রজেক্ট ডিরেক্টরি তৈরি
                projectDir = storage.createProjectDirectory(plan.slug, overwriteExisting = false)
                val initialFiles = plan.files.map { spec ->
                    ProjectFile(
                        relativePath = spec.relativePath,
                        language = ProjectFileLanguage.fromPath(spec.relativePath),
                        status = FileGenerationStatus.WAITING,
                        isAsset = spec.isAsset
                    )
                }
                _activeFiles.value = initialFiles
                _selectedFilePath.value = initialFiles.firstOrNull()?.relativePath

                val planSummary = buildPlanSummary(plan)
                projectObj = CreativeProject(
                    id = UUID.randomUUID().toString(),
                    name = plan.projectName,
                    slug = projectDir.name,
                    prompt = prompt,
                    category = plan.category,
                    objective = plan.objective,
                    designStyle = plan.designStyle,
                    planSummary = planSummary,
                    isSelfContained = plan.isSelfContained,
                    projectDirPath = projectDir.absolutePath,
                    entryFile = "index.html",
                    files = initialFiles
                )
                _currentProject.value = projectObj

                // মোট ধাপ = প্রতিটি ফাইল জেনারেশন + ভ্যালিডেশন
                val totalSteps = plan.files.size + 1
                var completedSteps = 0
                val generatedFiles = mutableListOf<ProjectFile>()

                for ((idx, spec) in plan.files.withIndex()) {
                    waitIfPaused()
                    val lang = ProjectFileLanguage.fromPath(spec.relativePath)
                    val fileState = when (lang) {
                        ProjectFileLanguage.HTML -> GenerationState.GENERATING_HTML
                        ProjectFileLanguage.CSS -> GenerationState.GENERATING_CSS
                        ProjectFileLanguage.JAVASCRIPT -> GenerationState.GENERATING_JAVASCRIPT
                        else -> GenerationState.GENERATING_ASSETS
                    }
                    markFileStatus(spec.relativePath, FileGenerationStatus.GENERATING)
                    _selectedFilePath.value = spec.relativePath
                    val startPct = computeRealPercent(completedSteps, totalSteps, basePct = 18, spanPct = 70)
                    updateProgress(
                        fileState,
                        startPct,
                        "${spec.relativePath} তৈরি করছি (${idx + 1}/${plan.files.size})…",
                        activeFile = spec.relativePath,
                        completedSteps = completedSteps,
                        totalSteps = totalSteps
                    )

                    val codeRes = withTimeout(130_000L) {
                        generator.generateFile(prompt, plan, spec, generatedFiles)
                    }
                    val content = codeRes.getOrElse { err ->
                        markFileStatus(spec.relativePath, FileGenerationStatus.FAILED, err.message)
                        // ইতিমধ্যে তৈরি ফাইলগুলো নিরাপদে সংরক্ষণ করি!
                        val partial = projectObj?.copy(files = _activeFiles.value)
                        if (partial != null) {
                            runCatching { storage.saveProject(partial) }
                            _currentProject.value = partial
                            refreshHistory()
                        }
                        failRun("${spec.relativePath} তৈরিতে ব্যর্থ: ${err.message}")
                        return@launch
                    }

                    // ডিস্কে প্রকৃত ফাইল সংরক্ষণ করি
                    storage.writeProjectFile(projectDir, spec.relativePath, content)
                    val readyFile = ProjectFile(
                        relativePath = spec.relativePath,
                        language = lang,
                        content = content,
                        status = FileGenerationStatus.READY,
                        isAsset = spec.isAsset,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    generatedFiles += readyFile
                    replaceFileEntry(readyFile)

                    completedSteps++
                    val donePct = computeRealPercent(completedSteps, totalSteps, basePct = 18, spanPct = 70)
                    _progress.value = _progress.value.copy(
                        progressPercent = donePct,
                        completedSteps = completedSteps,
                        totalSteps = totalSteps,
                        statusDetail = "${spec.relativePath} প্রস্তুত (${readyFile.lineCount} লাইন)।"
                    )
                    voiceAnnouncer.announceHalfwayIfNeeded(donePct)
                }

                // ধাপ ৮: ভ্যালিডেশন
                waitIfPaused()
                updateProgress(
                    GenerationState.VALIDATING_FILES,
                    90,
                    "HTML, CSS, JS কাঠামো ও নিরাপত্তা যাচাই করছি…",
                    completedSteps = completedSteps,
                    totalSteps = totalSteps
                )
                val finalFiles = _activeFiles.value.map { it.copy(status = FileGenerationStatus.VALIDATING) }
                _activeFiles.value = finalFiles
                val issues = CodeValidator.validate(finalFiles, "index.html")
                val validatedFiles = finalFiles.map { f ->
                    val fileErr = issues.firstOrNull {
                        it.severity == com.anas.ai.creative.models.ValidationIssue.Severity.ERROR &&
                            it.filePath.equals(f.relativePath, true)
                    }
                    f.copy(
                        status = if (fileErr != null) FileGenerationStatus.FAILED else FileGenerationStatus.READY,
                        errorMessage = fileErr?.message
                    )
                }
                _activeFiles.value = validatedFiles

                val savedProject = storage.saveProject(
                    projectObj.copy(
                        files = validatedFiles,
                        validationIssues = issues
                    )
                )
                _currentProject.value = savedProject
                refreshHistory()

                if (savedProject.hasErrors) {
                    val errMsg = issues.firstOrNull {
                        it.severity == com.anas.ai.creative.models.ValidationIssue.Severity.ERROR
                    }?.message ?: "ভ্যালিডেশনে ত্রুটি পাওয়া গেছে।"
                    failRun("কোড যাচাইয়ে ত্রুটি: $errMsg")
                    return@launch
                }

                // ধাপ ৯: প্রজেক্ট রেডি
                updateProgress(
                    GenerationState.PROJECT_READY,
                    95,
                    "${savedProject.name} প্রস্তুত! (${savedProject.files.size}টি ফাইল, ${savedProject.totalSizeBytes / 1024 + 1} KB)",
                    completedSteps = totalSteps,
                    totalSteps = totalSteps
                )

                // ধাপ ১০: স্বয়ংক্রিয় ব্রাউজার লঞ্চ (ইউজার চালু রাখলে)
                if (_autoOpenBrowser.value) {
                    updateProgress(GenerationState.OPENING_BROWSER, 98, "এক্সটার্নাল ব্রাউজারে ওপেন করছি…")
                    val launchRes = browserLauncher.openInExternalBrowser(savedProject)
                    voiceAnnouncer.announceBrowserIntentDispatched(launchRes.dispatched)
                    _progress.value = StudioProgress(
                        state = GenerationState.COMPLETED,
                        progressPercent = 100,
                        statusDetail = launchRes.messageBn,
                        completedSteps = totalSteps,
                        totalSteps = totalSteps,
                        browserLaunchConfirmed = launchRes.dispatched,
                        browserWarning = if (launchRes.dispatched) null else launchRes.messageBn
                    )
                    voiceAnnouncer.announceState(
                        GenerationState.COMPLETED,
                        if (launchRes.dispatched) {
                            "স্যার, প্রজেক্টটি তৈরি করে ব্রাউজার ওপেন করার নির্দেশ পাঠানো হয়েছে।"
                        } else {
                            "স্যার, প্রজেক্টটি প্রস্তুত। এক্সটার্নাল ব্রাউজার পাওয়া যায়নি, তাই অ্যাপের প্রিভিউতে দেখতে পারেন।"
                        }
                    )
                } else {
                    _progress.value = StudioProgress(
                        state = GenerationState.COMPLETED,
                        progressPercent = 100,
                        statusDetail = "প্রজেক্টটি সংরক্ষিত ও প্রস্তুত। 'ব্রাউজারে ওপেন করুন' বা প্রিভিউ ব্যবহার করুন।",
                        completedSteps = totalSteps,
                        totalSteps = totalSteps
                    )
                    voiceAnnouncer.announceState(GenerationState.COMPLETED)
                }
            } catch (_: CancellationException) {
                // ইতিমধ্যে cancelGeneration() স্টেট আপডেট করেছে
            } catch (t: Throwable) {
                failRun("অপ্রত্যাশিত ত্রুটি: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                paused = false
            }
        }
    }

    /** বিদ্যমান প্রজেক্টে লক্ষ্যভিত্তিক পরিবর্তন করে (সব ফাইল অপ্রয়োজনে রিজেনারেট না করে)। */
    fun modifyCurrentProject(changeRequest: String) {
        val current = _currentProject.value ?: return
        val request = changeRequest.trim()
        if (request.isEmpty()) return

        paused = false
        activeJob?.cancel()
        voiceAnnouncer.resetForNewRun()

        activeJob = scope.launch {
            try {
                updateProgress(GenerationState.UNDERSTANDING_REQUEST, 10, "পরিবর্তনের নির্দেশনা বুঝছি…")
                val modPlanRes = withTimeout(60_000L) { planner.planModification(current, request) }
                val modPlan = modPlanRes.getOrElse { err ->
                    failRun(err.message ?: "পরিবর্তনের পরিকল্পনা করা যায়নি।")
                    return@launch
                }

                val workingFiles = current.files.toMutableList()
                val totalSteps = modPlan.filesToUpdate.size + 1
                var completedSteps = 0

                for (relPath in modPlan.filesToUpdate) {
                    waitIfPaused()
                    val idx = workingFiles.indexOfFirst { it.relativePath.equals(relPath, true) }
                    if (idx < 0) continue
                    val target = workingFiles[idx]
                    val fileState = when (target.language) {
                        ProjectFileLanguage.HTML -> GenerationState.GENERATING_HTML
                        ProjectFileLanguage.CSS -> GenerationState.GENERATING_CSS
                        ProjectFileLanguage.JAVASCRIPT -> GenerationState.GENERATING_JAVASCRIPT
                        else -> GenerationState.GENERATING_ASSETS
                    }
                    _selectedFilePath.value = target.relativePath
                    workingFiles[idx] = target.copy(status = FileGenerationStatus.GENERATING)
                    _activeFiles.value = workingFiles.toList()

                    updateProgress(
                        fileState,
                        computeRealPercent(completedSteps, totalSteps, 20, 68),
                        "${target.relativePath} আপডেট করছি…",
                        activeFile = target.relativePath,
                        completedSteps = completedSteps,
                        totalSteps = totalSteps
                    )

                    val instruction = modPlan.instructionsByFile[relPath] ?: request
                    val newContentRes = withTimeout(120_000L) {
                        generator.modifyFile(current, target, instruction, request)
                    }
                    val newContent = newContentRes.getOrElse { err ->
                        workingFiles[idx] = target.copy(status = FileGenerationStatus.FAILED, errorMessage = err.message)
                        _activeFiles.value = workingFiles.toList()
                        failRun("${target.relativePath} আপডেট ব্যর্থ: ${err.message}")
                        return@launch
                    }

                    workingFiles[idx] = target.copy(
                        content = newContent,
                        status = FileGenerationStatus.READY,
                        errorMessage = null,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    _activeFiles.value = workingFiles.toList()
                    completedSteps++
                }

                updateProgress(GenerationState.VALIDATING_FILES, 92, "আপডেটেড ফাইল যাচাই করছি…")
                val issues = CodeValidator.validate(workingFiles, current.entryFile)
                val saved = storage.saveProject(
                    current.copy(
                        files = workingFiles,
                        validationIssues = issues,
                        modificationCount = current.modificationCount + 1
                    )
                )
                _currentProject.value = saved
                _activeFiles.value = saved.files
                refreshHistory()

                _progress.value = StudioProgress(
                    state = GenerationState.COMPLETED,
                    progressPercent = 100,
                    statusDetail = "আপডেট সম্পন্ন: ${modPlan.summaryBn}",
                    completedSteps = totalSteps,
                    totalSteps = totalSteps
                )
                voiceAnnouncer.announceState(
                    GenerationState.COMPLETED,
                    "স্যার, আপনার অনুরোধকৃত পরিবর্তনটি সফলভাবে সম্পন্ন হয়েছে।"
                )
            } catch (_: CancellationException) {
            } catch (t: Throwable) {
                failRun("আপডেট ত্রুটি: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    private suspend fun waitIfPaused() {
        while (paused) {
            delay(200)
        }
    }

    private fun updateProgress(
        state: GenerationState,
        percent: Int,
        detail: String,
        activeFile: String? = null,
        completedSteps: Int = _progress.value.completedSteps,
        totalSteps: Int = _progress.value.totalSteps
    ) {
        _progress.value = _progress.value.copy(
            state = state,
            progressPercent = percent.coerceIn(0, 100),
            statusDetail = detail,
            isPaused = paused,
            errorMessage = null,
            activeFileName = activeFile,
            completedSteps = completedSteps,
            totalSteps = totalSteps
        )
        voiceAnnouncer.announceState(state)
    }

    private fun failRun(message: String) {
        _progress.value = _progress.value.copy(
            state = GenerationState.FAILED,
            isPaused = false,
            statusDetail = message,
            errorMessage = message
        )
        voiceAnnouncer.announceState(GenerationState.FAILED, "স্যার, কাজটি সম্পন্ন করা যায়নি।")
    }

    private fun markFileStatus(path: String, status: FileGenerationStatus, error: String? = null) {
        _activeFiles.value = _activeFiles.value.map { f ->
            if (f.relativePath.equals(path, true)) f.copy(status = status, errorMessage = error) else f
        }
    }

    private fun replaceFileEntry(updated: ProjectFile) {
        _activeFiles.value = _activeFiles.value.map { f ->
            if (f.relativePath.equals(updated.relativePath, true)) updated else f
        }
    }

    private fun buildPlanSummary(plan: ProjectPlan): String = buildString {
        append(plan.category.labelBn).append(" • ").append(plan.designStyle)
        if (plan.interactiveFeatures.isNotEmpty()) {
            append("\nফিচার: ").append(plan.interactiveFeatures.take(4).joinToString(", "))
        }
    }

    companion object {
        internal fun computeRealPercent(completed: Int, total: Int, basePct: Int, spanPct: Int): Int {
            if (total <= 0) return basePct
            val ratio = (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            return (basePct + (spanPct * ratio)).toInt().coerceIn(0, 99)
        }
    }
}
