package com.anas.ai

import android.app.Activity
import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.util.Log
import com.anas.ai.access.AccessController
import com.anas.ai.core.AssistantEngine
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import kotlinx.coroutines.flow.MutableStateFlow

class AnasApp : Application(), Application.ActivityLifecycleCallbacks {
    lateinit var engine: AssistantEngine
        private set

    var messagingManager: com.anas.ai.messaging.MessagingAutomationManager? = null
        private set

    var proactiveManager: com.anas.ai.proactive.ProactiveAssistantManager? = null
        private set

    var aureliaPermissionManager: com.anas.ai.bridge.aurelia.AureliaPermissionStateManager? = null
        private set

    var aureliaConnectionManager: com.anas.ai.bridge.aurelia.AureliaConnectionManager? = null
        private set

    var aureliaBridgeClient: com.anas.ai.bridge.aurelia.AureliaBridgeClient? = null
        private set

    var aureliaCommandRouter: com.anas.ai.bridge.aurelia.AureliaCommandRouter? = null
        private set

    var callingAgentManager: com.anas.ai.calling.CallingAgentManager? = null
        private set

    var accessController: AccessController? = null
        private set

    @Volatile
    var creativeStudioEngine: com.anas.ai.creative.engine.CreativeStudioEngine? = null
        private set

    fun getOrCreateCreativeStudioEngine(): com.anas.ai.creative.engine.CreativeStudioEngine {
        creativeStudioEngine?.let { return it }
        return synchronized(this) {
            creativeStudioEngine ?: com.anas.ai.creative.engine.CreativeStudioEngine(this) {
                if (::engine.isInitialized) engine else null
            }.also { creativeStudioEngine = it }
        }
    }

    /** অ্যাপের কোনো স্ক্রিন সামনে থাকলে true; তখন ভাসমান ম্যাস্কট লুকানো থাকে। */
    val appVisible = MutableStateFlow(false)
    private var started = 0

    override fun onCreate() {
        super.onCreate()
        try {
            engine = AssistantEngine(this)
        } catch (t: Throwable) {
            Log.e("AnasApp", "Critical: Failed to initialize AssistantEngine", t)
        }
        try {
            if (::engine.isInitialized) {
                messagingManager = com.anas.ai.messaging.MessagingAutomationManager(this, engine.http, engine.store)
            }
        } catch (t: Throwable) {
            Log.e("AnasApp", "Failed to initialize MessagingAutomationManager", t)
        }
        try {
            proactiveManager = com.anas.ai.proactive.ProactiveAssistantManager(this)
        } catch (t: Throwable) {
            Log.e("AnasApp", "Failed to initialize ProactiveAssistantManager", t)
        }
        try {
            val permMgr = com.anas.ai.bridge.aurelia.AureliaPermissionStateManager(this)
            val connMgr = com.anas.ai.bridge.aurelia.AureliaConnectionManager(this, permMgr)
            val transport = com.anas.ai.bridge.aurelia.AidlBridgeTransport(connMgr)
            val client = com.anas.ai.bridge.aurelia.AureliaBridgeClient(permMgr, transport)
            val router = com.anas.ai.bridge.aurelia.AureliaCommandRouter(client)
            aureliaPermissionManager = permMgr
            aureliaConnectionManager = connMgr
            aureliaBridgeClient = client
            aureliaCommandRouter = router
        } catch (t: Throwable) {
            Log.e("AnasApp", "Failed to initialize Aurelia Bridge", t)
        }
        try {
            if (::engine.isInitialized) {
                callingAgentManager = com.anas.ai.calling.CallingAgentManager(
                    app = this,
                    http = engine.http,
                    keyStore = engine.store,
                    rootChecker = engine.rootChecker,
                    regularEngineProvider = { if (::engine.isInitialized) engine else null }
                )
            }
        } catch (t: Throwable) {
            Log.e("AnasApp", "Failed to initialize CallingAgentManager", t)
        }
        registerActivityLifecycleCallbacks(this)
        initFirebaseAndAccess()
    }

    private fun initFirebaseAndAccess() {
        try {
            FirebaseApp.initializeApp(this)
            val appCheck = FirebaseAppCheck.getInstance()
            val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            if (isDebuggable) {
                try {
                    val factoryCls = Class.forName("com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory")
                    val instance = factoryCls.getMethod("getInstance").invoke(null) as com.google.firebase.appcheck.AppCheckProviderFactory
                    appCheck.installAppCheckProviderFactory(instance)
                } catch (_: Throwable) {
                    appCheck.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
                }
            } else {
                appCheck.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
            }
        } catch (t: Throwable) {
            Log.w("AnasApp", "Firebase / App Check initialization warning: ${t.message}")
        }
        try {
            accessController = AccessController(this).also { it.initialize() }
        } catch (t: Throwable) {
            Log.e("AnasApp", "Failed to initialize AccessController", t)
        }
    }

    override fun onActivityStarted(activity: Activity) {
        val wasBg = started == 0
        started++
        appVisible.value = true
        if (wasBg) {
            accessController?.onAppOpened()
        }
    }

    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) appVisible.value = false
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
