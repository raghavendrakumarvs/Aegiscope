package com.aegiscope.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiAppClassifierTest {
    @Test fun indusUsesExactKnownPackageMatch() {
        val result = AiAppClassifier.classify("ai.sarvam.indus", "Indus")
        assertEquals(AiStatus.IDENTIFIED, result.status)
        assertTrue(result.evidence.first().contains("Exact package identifier"))
    }

    @Test fun knownPackageMatchIsCaseInsensitive() {
        assertEquals(AiStatus.IDENTIFIED, AiAppClassifier.classify("COM.OPENAI.CHATGPT", "ChatGPT").status)
    }

    @Test fun brandNameIsProbableRatherThanKnown() {
        val result = AiAppClassifier.classify("com.example.client", "Mistral")
        assertEquals(AiStatus.PROBABLE, result.status)
        assertTrue(result.evidence.first().contains("heuristic"))
    }

    @Test fun genericAssistantNameDoesNotCreateAiFalsePositive() {
        assertEquals(AiStatus.UNKNOWN, AiAppClassifier.classify("com.example.assistant", "Assistant").status)
    }

    @Test fun mlSdkManifestSignalIsSeparateFromAiProductClassification() {
        val result = AiAppClassifier.classify(
            "com.example.camera",
            "Camera",
            componentNames = listOf("com.google.mlkit.vision.barcode.BarcodeService")
        )
        assertEquals(AiStatus.ML_COMPONENTS, result.status)
        assertTrue(result.evidence.first().contains("does not prove active use"))
    }

    @Test fun unknownPackageWithoutSignalsRemainsUnknown() {
        assertEquals(AiStatus.UNKNOWN, AiAppClassifier.classify("com.example.app", "Example App").status)
    }

    @Test fun adjacentWordsMatchDistinctiveAiProductNames() {
        assertEquals(AiStatus.PROBABLE, AiAppClassifier.classify("com.example.meta", "Meta AI").status)
        assertEquals(AiStatus.PROBABLE, AiAppClassifier.classify("com.example.chat", "Le Chat").status)
        assertEquals(AiStatus.PROBABLE, AiAppClassifier.classify("com.example.character", "Character.AI").status)
    }

    @Test fun ambiguousBrandNamesRequireRecognisedPackageNamespace() {
        assertEquals(AiStatus.UNKNOWN, AiAppClassifier.classify("com.example.gemini.notes", "Gemini").status)
        assertEquals(AiStatus.UNKNOWN, AiAppClassifier.classify("com.example.jasper.notes", "Jasper").status)
        assertEquals(AiStatus.UNKNOWN, AiAppClassifier.classify("com.example.blackbox.notes", "Blackbox").status)
        assertEquals(AiStatus.PROBABLE, AiAppClassifier.classify("com.google.android.apps.gemini", "Gemini").status)
        assertEquals(AiStatus.PROBABLE, AiAppClassifier.classify("ai.jasper.mobile", "Jasper").status)
        assertEquals(AiStatus.PROBABLE, AiAppClassifier.classify("ai.blackbox.app", "Blackbox").status)
    }

}
