package com.anas.ai

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import com.anas.ai.core.AssistantEngine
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
    }

    override fun onActivityStarted(activity: Activity) {
        started++
        appVisible.value = true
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
