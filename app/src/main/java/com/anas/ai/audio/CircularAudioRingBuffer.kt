package com.anas.ai.audio

/**
 * ১৬ kHz, Mono, PCM 16-bit অডিওর জন্য ৪ সেকেন্ডের (128,000 বাইট) থ্রেড-সেফ সার্কুলার রিং বাফার।
 * WebSocket কানেক্ট হওয়া বা প্রি-রোল হ্যান্ডঅফের সময় শুরুর অডিও ফ্রেম ধরে রাখতে ব্যবহৃত হয়।
 */
class CircularAudioRingBuffer(
    private val capacityBytes: Int = DEFAULT_4S_CAPACITY_BYTES
) {
    private val buffer = ByteArray(capacityBytes)
    private var writePos = 0
    private var filledBytes = 0
    private val lock = Any()

    fun write(data: ByteArray) {
        if (data.isEmpty()) return
        synchronized(lock) {
            if (data.size >= capacityBytes) {
                val offset = data.size - capacityBytes
                System.arraycopy(data, offset, buffer, 0, capacityBytes)
                writePos = 0
                filledBytes = capacityBytes
                return
            }
            val firstPart = minOf(data.size, capacityBytes - writePos)
            System.arraycopy(data, 0, buffer, writePos, firstPart)
            val remaining = data.size - firstPart
            if (remaining > 0) {
                System.arraycopy(data, firstPart, buffer, 0, remaining)
            }
            writePos = (writePos + data.size) % capacityBytes
            filledBytes = minOf(capacityBytes, filledBytes + data.size)
        }
    }

    fun readAll(): ByteArray = synchronized(lock) {
        if (filledBytes == 0) return ByteArray(0)
        val out = ByteArray(filledBytes)
        val start = (writePos - filledBytes + capacityBytes) % capacityBytes
        val firstPart = minOf(filledBytes, capacityBytes - start)
        System.arraycopy(buffer, start, out, 0, firstPart)
        val remaining = filledBytes - firstPart
        if (remaining > 0) {
            System.arraycopy(buffer, 0, out, firstPart, remaining)
        }
        out
    }

    fun readLastBytes(numBytes: Int): ByteArray = synchronized(lock) {
        if (filledBytes == 0 || numBytes <= 0) return ByteArray(0)
        val toRead = minOf(numBytes, filledBytes)
        val out = ByteArray(toRead)
        val start = (writePos - toRead + capacityBytes) % capacityBytes
        val firstPart = minOf(toRead, capacityBytes - start)
        System.arraycopy(buffer, start, out, 0, firstPart)
        val remaining = toRead - firstPart
        if (remaining > 0) {
            System.arraycopy(buffer, 0, out, firstPart, remaining)
        }
        out
    }

    fun size(): Int = synchronized(lock) { filledBytes }

    fun clear() = synchronized(lock) {
        writePos = 0
        filledBytes = 0
        buffer.fill(0)
    }

    companion object {
        // 16,000 samples/sec * 2 bytes/sample * 4 seconds = 128,000 bytes
        const val DEFAULT_4S_CAPACITY_BYTES = 16_000 * 2 * 4
    }
}
