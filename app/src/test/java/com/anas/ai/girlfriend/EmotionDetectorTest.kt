package com.anas.ai.girlfriend

import org.junit.Assert.assertEquals
import org.junit.Test

class EmotionDetectorTest {

    @Test
    fun testDetectHappy() {
        val emotion = EmotionDetector.detect("আজকে আমি অনেক খুশি এবং মনে অনেক আনন্দ!")
        assertEquals(EmotionDetector.DetectedEmotion.HAPPY, emotion)
    }

    @Test
    fun testDetectSad() {
        val emotion = EmotionDetector.detect("আজকে খুব দুঃখিত এবং মন খারাপ লাগছে, কান্না পাচ্ছে।")
        assertEquals(EmotionDetector.DetectedEmotion.SAD, emotion)
    }

    @Test
    fun testDetectFrustrated() {
        val emotion = EmotionDetector.detect("সব কাজে খুব বিরক্ত আর কঠিন সমস্যা লাগছে!")
        assertEquals(EmotionDetector.DetectedEmotion.FRUSTRATED, emotion)
    }

    @Test
    fun testDetectAnxious() {
        val emotion = EmotionDetector.detect("কালকের পরীক্ষা নিয়ে অনেক চিন্তা আর ভয় লাগছে।")
        assertEquals(EmotionDetector.DetectedEmotion.ANXIOUS, emotion)
    }

    @Test
    fun testDetectAngry() {
        val emotion = EmotionDetector.detect("আমার প্রচণ্ড রাগ হচ্ছে!")
        assertEquals(EmotionDetector.DetectedEmotion.ANGRY, emotion)
    }

    @Test
    fun testDetectNeutral() {
        val emotion = EmotionDetector.detect("আজকে অফিসের মিটিং ২টায়।")
        assertEquals(EmotionDetector.DetectedEmotion.NEUTRAL, emotion)
    }

    @Test
    fun testBlankReturnsNeutral() {
        assertEquals(EmotionDetector.DetectedEmotion.NEUTRAL, EmotionDetector.detect(""))
        assertEquals(EmotionDetector.DetectedEmotion.NEUTRAL, EmotionDetector.detect("   "))
    }
}
