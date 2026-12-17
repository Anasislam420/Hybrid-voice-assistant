package com.anas.ai.bridge.aurelia

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AureliaCommandRouterTest {

    private lateinit var permManager: AureliaPermissionStateManager
    private lateinit var transport: FakeAureliaBridgeTransport
    private lateinit var client: AureliaBridgeClient
    private lateinit var router: AureliaCommandRouter

    @Before
    fun setup() {
        permManager = AureliaPermissionStateManager(context = null)
        permManager.savePairing("valid_tok")
        transport = FakeAureliaBridgeTransport()
        client = AureliaBridgeClient(permManager, transport)
        router = AureliaCommandRouter(client)
    }

    @Test
    fun testBengaliNumeralNormalizationAndExpenseRouting() {
        val result = router.parseNaturalCommand("আজকে ৫৫০ টাকা খাবার খরচ করেছি")
        assertTrue(result is RouteResult.Ready)
        val ready = result as RouteResult.Ready
        assertEquals("add_expense", ready.action)
        assertEquals(550.0, ready.payload.getDouble("amount"), 0.01)
        assertEquals("FOOD", ready.payload.getString("category"))
        assertEquals("BDT", ready.payload.getString("currency"))
    }

    @Test
    fun testEnglishIncomeRouting() {
        val result = router.parseNaturalCommand("Add 200 USD freelance income")
        assertTrue(result is RouteResult.Ready)
        val ready = result as RouteResult.Ready
        assertEquals("add_income", ready.action)
        assertEquals(200.0, ready.payload.getDouble("amount"), 0.01)
        assertEquals("FREELANCE", ready.payload.getString("category"))
        assertEquals("USD", ready.payload.getString("currency"))
    }

    @Test
    fun testClarificationWhenAmountMissing() {
        val result = router.parseNaturalCommand("খাবার খরচ যোগ করো")
        assertTrue(result is RouteResult.NeedsClarification)
    }

    @Test
    fun testClarificationWhenSavingsGoalNameMissing() {
        val result = router.parseNaturalCommand("৫০০ টাকা সেভিংস জমা রাখো")
        assertTrue(result is RouteResult.NeedsClarification)
    }

    @Test
    fun testTotalBalanceNaturalExecution() = runBlocking {
        transport.nextExecuteResponse = JSONObject()
            .put("protocol_version", 1)
            .put("request_id", "anas_bal")
            .put("success", true)
            .put("status", "SUCCESS")
            .put("data", JSONObject().put("total_balance", 12500.0).put("currency", "BDT"))
            .toString()

        val (ok, msg) = router.executeNaturalCommand("আমার মোট ব্যালেন্স কত?")
        assertTrue(ok)
        assertTrue(msg.contains("12500.0"))
    }

    @Test
    fun testToolActionClarificationForMissingTransactionId() = runBlocking {
        val out = router.executeToolAction("delete_transaction", JSONObject())
        assertFalse(out.getBoolean("ok"))
        assertTrue(out.optBoolean("needs_clarification"))
    }
}
