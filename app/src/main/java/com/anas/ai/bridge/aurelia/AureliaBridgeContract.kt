package com.anas.ai.bridge.aurelia

import org.json.JSONObject

object AureliaBridgeContract {
    const val AURELIA_PACKAGE = "com.aistudio.aureliavault.qxmzpk"
    const val AURELIA_SERVICE_CLASS = "com.example.bridge.AureliaBridgeService"
    const val AURELIA_BIND_ACTION = "com.aistudio.aureliavault.qxmzpk.ACTION_BIND_BRIDGE"
    const val ANAS_PACKAGE = "com.anas.ai"
    const val PROTOCOL_VERSION = 1

    const val MODE_CONFIRMATION = "CONFIRMATION"
    const val MODE_AUTOMATIC = "AUTOMATIC"

    const val DEFAULT_CURRENCY = "BDT"
    val SUPPORTED_CURRENCIES = setOf("BDT", "USD", "INR", "EUR", "GBP")

    val EXPENSE_CATEGORIES = setOf(
        "FOOD", "TRANSPORT", "SHOPPING", "BILLS", "HEALTH",
        "ENTERTAINMENT", "EDUCATION", "FAMILY", "OTHER"
    )

    val INCOME_CATEGORIES = setOf(
        "SALARY", "BUSINESS", "FREELANCE", "INVESTMENT", "GIFT", "OTHER"
    )

    val ALLOWED_ACTIONS = setOf(
        // Transactions
        "add_expense", "add_income", "get_transactions", "get_transaction_details",
        "update_transaction", "delete_transaction",
        // Wallets
        "get_wallets", "get_wallet_balance", "get_total_balance", "get_wallet_details",
        // Savings
        "get_savings_goals", "create_savings_goal", "add_savings_deposit",
        "get_savings_progress", "get_deposit_history",
        // Budgets
        "get_budgets", "create_budget", "update_budget", "get_budget_status", "get_budget_warnings",
        // Analytics
        "get_monthly_summary", "get_yearly_summary", "get_monthly_income",
        "get_monthly_expense", "get_financial_summary",
        // App / Sync
        "get_connection_status", "get_app_status", "get_user_profile",
        "get_sync_status", "get_supported_actions", "get_api_version"
    )
}

enum class BridgeConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    FAILED
}

data class AureliaResponse(
    val protocolVersion: Int = AureliaBridgeContract.PROTOCOL_VERSION,
    val requestId: String = "",
    val success: Boolean = false,
    val status: String = "ERROR",
    val errorCode: String? = null,
    val data: JSONObject? = null,
    val message: String = ""
)
