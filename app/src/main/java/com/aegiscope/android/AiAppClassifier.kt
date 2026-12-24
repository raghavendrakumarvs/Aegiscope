package com.aegiscope.android

/**
 * Offline, explainable assessment based only on package identity, app label,
 * and manifest information Android exposes through PackageManager.
 *
 * It does not inspect another app's private bytecode, runtime behaviour,
 * SDK dependency graph, encrypted traffic, or publisher signing certificates.
 */
internal object AiAppClassifier {
    private val knownPackages = mapOf(
        "com.openai.chatgpt" to "Exact package identifier matches the maintained ChatGPT catalogue.",
        "ai.sarvam.indus" to "Exact package identifier matches the Indus by Sarvam catalogue entry.",
        "com.anthropic.claude" to "Exact package identifier matches the Claude catalogue.",
        "com.google.android.apps.bard" to "Exact package identifier matches the Gemini catalogue.",
        "com.microsoft.copilot" to "Exact package identifier matches the Microsoft Copilot catalogue.",
        "com.perplexity.ai" to "Exact package identifier matches the Perplexity catalogue.",
        "com.poe.android" to "Exact package identifier matches the Poe catalogue.",
        "com.deepseek.chat" to "Exact package identifier matches the DeepSeek catalogue.",
        "ai.x.grok" to "Exact package identifier matches the Grok catalogue."
    )

    // Avoid generic tokens such as "AI", "assistant", "smart", "camera" or
    // "voice", which would create too many false positives.
    private val probableBrandTokens = setOf(
        "openai", "chatgpt", "anthropic", "claude", "gemini", "bard",
        "copilot", "perplexity", "deepseek", "grok", "mistral",
        "midjourney", "characterai", "poe", "sarvam", "indus",
        "krutrim", "llama", "qwen", "kimi", "zhipu", "minimax",
        "youai", "phind", "janitorai", "replika", "huggingchat",
        "huggingface", "blackbox", "writesonic", "jasper", "rytr",
        "notionai", "metaai", "lechat"
    )

    // Manifest indicators suggest a possible ML capability; they do not prove
    // that the library is active or that the application is an AI product.
    private val manifestSdkIndicators = mapOf(
        "org.tensorflow" to "TensorFlow / TensorFlow Lite component",
        "org.pytorch" to "PyTorch component",
        "ai.onnxruntime" to "ONNX Runtime component",
        "com.microsoft.onnxruntime" to "Microsoft ONNX Runtime component",
        "com.google.mlkit" to "Google ML Kit component",
        "com.google.mediapipe" to "MediaPipe component",
        "com.google.android.odml" to "Android on-device ML component",
        "com.qualcomm.qti.ai" to "Qualcomm AI Engine component"
    )

    data class Assessment(val status: AiStatus, val evidence: List<String>)

    fun classify(
        packageName: String,
        appLabel: String,
        componentNames: List<String> = emptyList(),
        metadataKeys: List<String> = emptyList()
    ): Assessment {
        knownPackages[packageName.lowercase()]?.let {
            return Assessment(AiStatus.IDENTIFIED, listOf(it))
        }

        val packageTokens = tokenize(packageName)
        val labelTokens = tokenize(appLabel)
        val match = probableBrandTokens.firstOrNull { it in packageTokens || it in labelTokens }
        if (match != null) {
            return Assessment(
                AiStatus.PROBABLE,
                listOf("App name or package contains the AI product/brand indicator '$match'. This is a heuristic, not publisher verification.")
            )
        }

        val manifestText = (componentNames + metadataKeys).joinToString(" ").lowercase()
        val sdkMatches = manifestSdkIndicators.filterKeys { manifestText.contains(it) }
        if (sdkMatches.isNotEmpty()) {
            return Assessment(
                AiStatus.ML_COMPONENTS,
                sdkMatches.values.map { "Manifest indicator: $it. This suggests an AI/ML capability; it does not prove active use or make the app an AI product." }
            )
        }

        return Assessment(
            AiStatus.UNKNOWN,
            listOf("No catalogue, product-name, or recognised manifest-component indicator was found. Private code and embedded functionality are not inspected.")
        )
    }

    private fun tokenize(value: String): Set<String> =
        Regex("[a-z0-9]+").findAll(value.lowercase()).map { it.value }.toSet()
}
