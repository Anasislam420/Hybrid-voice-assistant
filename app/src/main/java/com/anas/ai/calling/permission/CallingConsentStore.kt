package com.anas.ai.calling.permission

import android.content.Context
import android.content.SharedPreferences
import com.anas.ai.calling.core.ContactPermissionState
import com.anas.ai.calling.core.SupportedCallingApp
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class ContactPermissionRecord(
    val contactKey: String,
    val displayName: String,
    val app: SupportedCallingApp,
    val state: ContactPermissionState,
    val approvalType: String,
    val lastInteractionMs: Long = System.currentTimeMillis(),
    val approvedAt: Long? = if (state == ContactPermissionState.APPROVED || state == ContactPermissionState.TEMPORARY_APPROVED) lastInteractionMs else null,
    val revokedAt: Long? = null
) {
    val contactIdentifier: String get() = contactKey
    val applicationPackage: String get() = app.packages.first()
    val authorizationState: ContactPermissionState get() = state
    val authorizationType: String get() = approvalType
}

typealias ContactAuthorization = ContactPermissionRecord

/**
 * Persistent store for contact call permissions (UNKNOWN, APPROVED, BLOCKED, TEMPORARY_APPROVED).
 */
class CallingConsentStore(context: Context? = null) {

    private val prefs: SharedPreferences? =
        context?.getSharedPreferences("anas_calling_contacts", Context.MODE_PRIVATE)

    private val cache = ConcurrentHashMap<String, ContactPermissionRecord>()

    init {
        loadFromPrefs()
    }

    fun getRecord(contactKey: String): ContactPermissionRecord? = cache[contactKey]

    fun getAllRecords(): List<ContactPermissionRecord> =
        cache.values.sortedByDescending { it.lastInteractionMs }

    fun putRecord(record: ContactPermissionRecord) {
        cache[record.contactKey] = record
        persist()
    }

    fun removeRecord(contactKey: String) {
        cache.remove(contactKey)
        persist()
    }

    fun clearTemporaryApprovals() {
        val tempKeys = cache.values
            .filter { it.state == ContactPermissionState.TEMPORARY_APPROVED }
            .map { it.contactKey }
        if (tempKeys.isNotEmpty()) {
            tempKeys.forEach { cache.remove(it) }
            persist()
        }
    }

    fun clearAll() {
        cache.clear()
        prefs?.edit()?.clear()?.apply()
    }

    private fun loadFromPrefs() {
        val raw = prefs?.getString(KEY_RECORDS, null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val appId = o.optString("app", "whatsapp")
                val app = SupportedCallingApp.entries.firstOrNull { it.id == appId } ?: SupportedCallingApp.WHATSAPP
                val stateStr = o.optString("state", "UNKNOWN")
                val state = try {
                    ContactPermissionState.valueOf(stateStr)
                } catch (_: Exception) {
                    ContactPermissionState.UNKNOWN
                }
                // Never carry over TEMPORARY_APPROVED across process restarts
                if (state == ContactPermissionState.TEMPORARY_APPROVED) continue
                val key = o.optString("key", "")
                if (key.isBlank()) continue
                cache[key] = ContactPermissionRecord(
                    contactKey = key,
                    displayName = o.optString("name", key),
                    app = app,
                    state = state,
                    approvalType = o.optString("approval_type", state.name),
                    lastInteractionMs = o.optLong("last_ms", System.currentTimeMillis())
                )
            }
        } catch (_: Throwable) {}
    }

    private fun persist() {
        val p = prefs ?: return
        val arr = JSONArray()
        for (r in cache.values) {
            if (r.state == ContactPermissionState.TEMPORARY_APPROVED) continue
            arr.put(
                JSONObject()
                    .put("key", r.contactKey)
                    .put("name", r.displayName)
                    .put("app", r.app.id)
                    .put("state", r.state.name)
                    .put("approval_type", r.approvalType)
                    .put("last_ms", r.lastInteractionMs)
            )
        }
        p.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_RECORDS = "contact_records_json"
    }
}
