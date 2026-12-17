package com.anas.ai.bridge.aurelia

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import com.example.bridge.IAureliaBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Manages the Android Bound Service lifecycle to AURELIA's AureliaBridgeService.
 * Runs all binding/Binder operations off the main thread, verifies AURELIA's package &
 * signing certificate SHA-256, handles IBinder.DeathRecipient, and retries with backoff.
 */
class AureliaConnectionManager(
    private val context: Context,
    private val permissionManager: AureliaPermissionStateManager,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val _connectionState = MutableStateFlow(BridgeConnectionState.DISCONNECTED)
    val connectionState: StateFlow<BridgeConnectionState> = _connectionState.asStateFlow()

    private val connectMutex = Mutex()
    @Volatile
    private var bridge: IAureliaBridge? = null
    @Volatile
    private var activeBinder: IBinder? = null
    @Volatile
    private var connectDeferred: CompletableDeferred<IAureliaBridge?>? = null
    @Volatile
    private var isBound = false
    @Volatile
    private var lastError: String? = null

    private var retryCount = 0

    private val deathRecipient = IBinder.DeathRecipient {
        Log.w(TAG, "AURELIA binder died")
        handleBinderLost(shouldReconnect = true)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) {
                _connectionState.value = BridgeConnectionState.FAILED
                connectDeferred?.complete(null)
                return
            }
            try {
                service.linkToDeath(deathRecipient, 0)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to linkToDeath", t)
            }
            activeBinder = service
            val stub = IAureliaBridge.Stub.asInterface(service)
            bridge = stub
            retryCount = 0
            lastError = null
            _connectionState.value = BridgeConnectionState.CONNECTED
            connectDeferred?.complete(stub)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "AURELIA service disconnected")
            handleBinderLost(shouldReconnect = true)
        }

        override fun onBindingDied(name: ComponentName?) {
            Log.w(TAG, "AURELIA binding died")
            handleBinderLost(shouldReconnect = true)
        }

        override fun onNullBinding(name: ComponentName?) {
            Log.e(TAG, "AURELIA returned null binding")
            lastError = "AURELIA returned null binding"
            _connectionState.value = BridgeConnectionState.FAILED
            connectDeferred?.complete(null)
        }
    }

    fun isAureliaInstalled(): Boolean {
        return try {
            context.packageManager.getPackageInfo(AureliaBridgeContract.AURELIA_PACKAGE, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getVerifiedAureliaCertSha256(): String? =
        AureliaPermissionStateManager.getPackageSigningCertSha256(context, AureliaBridgeContract.AURELIA_PACKAGE)

    fun getLastError(): String? = lastError

    suspend fun ensureConnected(): IAureliaBridge? = withContext(Dispatchers.IO) {
        bridge?.let { existing ->
            if (activeBinder?.isBinderAlive == true) return@withContext existing
        }

        connectMutex.withLock {
            bridge?.let { existing ->
                if (activeBinder?.isBinderAlive == true) return@withLock existing
            }

            if (!isAureliaInstalled()) {
                lastError = "AURELIA app is not installed."
                _connectionState.value = BridgeConnectionState.FAILED
                return@withLock null
            }

            // Verify AURELIA's signing certificate before trusting the bound service
            val actualCert = getVerifiedAureliaCertSha256()
            if (actualCert == null) {
                lastError = "Could not verify AURELIA signing certificate."
                _connectionState.value = BridgeConnectionState.FAILED
                return@withLock null
            }
            val pinned = permissionManager.pinnedAureliaCertSha256
            if (!pinned.isNullOrBlank() && !pinned.equals(actualCert, ignoreCase = true)) {
                lastError = "AURELIA signing certificate mismatch."
                _connectionState.value = BridgeConnectionState.FAILED
                return@withLock null
            }

            return@withLock bindWithRetry()
        }
    }

    private suspend fun bindWithRetry(): IAureliaBridge? {
        for (attempt in 0..MAX_RETRIES) {
            _connectionState.value = if (attempt == 0) {
                BridgeConnectionState.CONNECTING
            } else {
                BridgeConnectionState.RECONNECTING
            }

            val deferred = CompletableDeferred<IAureliaBridge?>()
            connectDeferred = deferred

            val intent = Intent(AureliaBridgeContract.AURELIA_BIND_ACTION).apply {
                component = ComponentName(
                    AureliaBridgeContract.AURELIA_PACKAGE,
                    AureliaBridgeContract.AURELIA_SERVICE_CLASS
                )
            }

            val bound = try {
                context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            } catch (t: Throwable) {
                Log.e(TAG, "bindService failed on attempt $attempt", t)
                lastError = t.message ?: "bindService failed"
                false
            }

            if (bound) {
                isBound = true
                val result = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { deferred.await() }
                if (result != null) {
                    return result
                }
                lastError = "Connection to AURELIA timed out."
                unbindInternal()
            } else {
                lastError = "Failed to bind to AURELIA service."
            }

            if (attempt < MAX_RETRIES) {
                val backoffMs = 400L * (1 shl attempt)
                delay(backoffMs)
            }
        }

        _connectionState.value = BridgeConnectionState.FAILED
        return null
    }

    private fun handleBinderLost(shouldReconnect: Boolean) {
        try {
            activeBinder?.unlinkToDeath(deathRecipient, 0)
        } catch (_: Throwable) {}
        activeBinder = null
        bridge = null
        connectDeferred?.complete(null)
        connectDeferred = null

        if (shouldReconnect && retryCount < MAX_RETRIES) {
            retryCount++
            _connectionState.value = BridgeConnectionState.RECONNECTING
            scope.launch {
                delay(500L * retryCount)
                ensureConnected()
            }
        } else {
            _connectionState.value = BridgeConnectionState.DISCONNECTED
        }
    }

    fun disconnect() {
        retryCount = MAX_RETRIES
        unbindInternal()
        _connectionState.value = BridgeConnectionState.DISCONNECTED
    }

    private fun unbindInternal() {
        try {
            activeBinder?.unlinkToDeath(deathRecipient, 0)
        } catch (_: Throwable) {}
        if (isBound) {
            try {
                context.unbindService(serviceConnection)
            } catch (_: Throwable) {}
            isBound = false
        }
        activeBinder = null
        bridge = null
        connectDeferred?.complete(null)
        connectDeferred = null
    }

    companion object {
        private const val TAG = "AureliaConnManager"
        private const val CONNECT_TIMEOUT_MS = 5_000L
        private const val MAX_RETRIES = 3
    }
}
