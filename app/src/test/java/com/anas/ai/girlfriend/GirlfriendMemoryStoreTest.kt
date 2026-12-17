package com.anas.ai.girlfriend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GirlfriendMemoryStoreTest {

    private lateinit var store: GirlfriendMemoryStore

    @Before
    fun setup() {
        store = GirlfriendMemoryStore(context = null)
        store.clear()
    }

    @Test
    fun testPutAndGet() {
        store.put("প্রিয়_গান", "আধো আলোয়", GirlfriendMemoryStore.MemoryCategory.PREFERENCE)
        val value = store.get("প্রিয়_গান")
        assertEquals("আধো আলোয়", value)
    }

    @Test
    fun testGetByCategory() {
        store.put("ট্যুর", "সাজেক যাওয়ার প্ল্যান", GirlfriendMemoryStore.MemoryCategory.PLAN)
        store.put("পরীক্ষা", "বিসিএস প্রিলি", GirlfriendMemoryStore.MemoryCategory.PLAN)
        store.put("খাবার", "বিরিয়ানি", GirlfriendMemoryStore.MemoryCategory.PREFERENCE)

        val plans = store.getByCategory(GirlfriendMemoryStore.MemoryCategory.PLAN)
        assertEquals(2, plans.size)
        assertTrue(plans.any { it.key == "ট্যুর" })
        assertTrue(plans.any { it.key == "পরীক্ষা" })
    }

    @Test
    fun testSearch() {
        store.put("প্রিয়_বই", "গীতাঞ্জলি", GirlfriendMemoryStore.MemoryCategory.INTEREST)
        store.put("অফিস_কাজ", "নতুন সফটওয়্যার রিলিজ", GirlfriendMemoryStore.MemoryCategory.PROJECT)

        val results = store.search("গীতাঞ্জলি")
        assertEquals(1, results.size)
        assertEquals("প্রিয়_বই", results.first().key)
    }

    @Test
    fun testRemoveAndClear() {
        store.put("নোট১", "তথ্য ১")
        store.put("নোট২", "তথ্য ২")
        assertEquals(2, store.getAllRecent().size)

        store.remove("নোট১")
        assertNull(store.get("নোট১"))
        assertNotNull(store.get("নোট২"))

        store.clear()
        assertEquals(0, store.getAllRecent().size)
    }

    @Test
    fun testContextSummary() {
        val emptySummary = store.getContextSummary()
        assertTrue(emptySummary.contains("কোনো পূর্বের মেমরি নেই"))

        store.put("প্রিয় খাবার", "খিচুড়ি", GirlfriendMemoryStore.MemoryCategory.PREFERENCE)
        store.put("আগামীকাল", "ডাক্তারের কাছে যাওয়া", GirlfriendMemoryStore.MemoryCategory.PLAN)

        val summary = store.getContextSummary()
        assertTrue(summary.contains("খিচুড়ি"))
        assertTrue(summary.contains("ডাক্তার"))
        assertTrue(summary.contains("ব্যবহারকারীর সাম্প্রতিক প্রসঙ্গ"))
    }

    @Test
    fun testExtractAndStoreMemories() {
        store.extractAndStoreMemories("কালকে আমার একটা চাকরির ইন্টারভিউ দেওয়ার পরিকল্পনা আছে")
        val plans = store.getByCategory(GirlfriendMemoryStore.MemoryCategory.PLAN)
        assertTrue("Plan should be extracted", plans.isNotEmpty())

        store.extractAndStoreMemories("আমার বিরিয়ানি খেতে খুব ভালো লাগে")
        val prefs = store.getByCategory(GirlfriendMemoryStore.MemoryCategory.PREFERENCE)
        assertTrue("Preference should be extracted", prefs.isNotEmpty())

        store.extractAndStoreMemories("আমি একটা অ্যান্ড্রয়েড অ্যাপ প্রজেক্ট তৈরি করছি")
        val projects = store.getByCategory(GirlfriendMemoryStore.MemoryCategory.PROJECT)
        assertTrue("Project should be extracted", projects.isNotEmpty())

        store.extractAndStoreMemories("আমার নাম তানভীর")
        val info = store.getByCategory(GirlfriendMemoryStore.MemoryCategory.PERSONAL_INFO)
        assertTrue("Personal info should be extracted", info.isNotEmpty())
    }

    @Test
    fun testExpiredEntryNotReturned() {
        // Entry with 1ms TTL
        store.put("ক্ষণস্থায়ী", "দ্রুত মুছবে", GirlfriendMemoryStore.MemoryCategory.TOPIC, customTtlMs = 1L)
        Thread.sleep(10)
        assertNull("Expired entry should not be returned", store.get("ক্ষণস্থায়ী"))
    }
}
