package com.anas.ai.calling.automation

import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.calling.detection.CallDetectionEvent
import com.anas.ai.calling.detection.DetectionSource

class CallingAppAccessibilityController(
    private val whatsAppAdapter: WhatsAppCallAdapter = WhatsAppCallAdapter(),
    private val messengerAdapter: MessengerCallAdapter = MessengerCallAdapter(),
    private val imoAdapter: ImoCallAdapter = ImoCallAdapter()
) {
    fun evaluateScreen(
        app: SupportedCallingApp,
        packageName: String,
        className: String,
        visibleTexts: List<String>,
        source: DetectionSource
    ): CallDetectionEvent {
        val adapter = when (app) {
            SupportedCallingApp.WHATSAPP -> whatsAppAdapter
            SupportedCallingApp.MESSENGER -> messengerAdapter
            SupportedCallingApp.IMO -> imoAdapter
        }
        return adapter.evaluateScreen(packageName, className, visibleTexts, source)
    }
}
