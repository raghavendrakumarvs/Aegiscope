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
        "com.openai.chatgpt" to "Exact package identifier matches the maintained ChatGPT catalogue entry.",
        "ai.sarvam.indus" to "Exact package identifier matches the Indus by Sarvam catalogue entry.",
        "com.anthropic.claude" to "Exact package identifier matches the Claude catalogue entry.",
        "com.google.android.apps.bard" to "Exact package identifier matches the Gemini catalogue entry.",
        "com.microsoft.copilot" to "Exact package identifier matches the Microsoft Copilot catalogue entry.",
        "com.perplexity.ai" to "Exact package identifier matches the Perplexity catalogue entry.",
        "com.poe.android" to "Exact package identifier matches the Poe catalogue entry.",
        "com.deepseek.chat" to "Exact package identifier matches the DeepSeek catalogue entry.",
        "ai.x.grok" to "Exact package identifier matches the Grok catalogue entry."
    )

    // Ambiguous common product words are deliberately excluded from this set.
    // They require a corroborating package namespace below.
    private val probableBrandTokens = setOf(
        "openai", "chatgpt", "anthropic", "claude",
        "copilot", "perplexity", "deepseek", "grok", "mistral",
        "midjourney", "characterai", "poe", "sarvam",
        "krutrim", "llama", "qwen", "kimi", "zhipu", "minimax",
        "youai", "phind", "janitorai", "replika", "huggingchat",
        "huggingface", "writesonic", "notionai", "metaai", "lechat"
    )

    private val ambiguousBrandPrefixes = mapOf(
        "gemini" to listOf("com.google.android.apps.bard", "com.google.android.apps.gemini", "com.google.ai"),
        "bard" to listOf("com.google.android.apps.bard"),
        "indus" to listOf("ai.sarvam"),
        "jasper" to listOf("com.jasper", "ai.jasper"),
        "blackbox" to listOf("com.blackbox", "ai.blackbox")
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
        val normalizedPackage = packageName.lowercase()
        knownPackages[normalizedPackage]?.let {
            return Assessment(AiStatus.IDENTIFIED, listOf(it))
        }

        val packageTokens = tokenize(packageName)
        val labelTokens = tokenize(appLabel)
        val probableMatch = probableBrandTokens.firstOrNull {
            it in packageTokens || it in labelTokens
        }
        if (probableMatch != null) {
            return Assessment(
                AiStatus.PROBABLE,
                listOf("Distinctive AI product/brand indicator '$probableMatch' found in the app name or package. This is a heuristic, not publisher verification.")
            )
        }

        val ambiguousMatch = ambiguousBrandPrefixes.entries.firstOrNull { (brand, prefixes) ->
            (brand in packageTokens || brand in labelTokens) &&
                prefixes.any { normalizedPackage.startsWith(it) }
        }
        if (ambiguousMatch != null) {
            return Assessment(
                AiStatus.PROBABLE,
                listOf("Ambiguous name '${ambiguousMatch.key}' is corroborated by a recognised publisher/package namespace. This remains a heuristic, not publisher verification.")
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
            listOf("No catalogue, distinctive product-name, corroborated ambiguous-name, or recognised manifest-component indicator was found. Private code and embedded functionality are not inspected.")
        )
    }

    /**
     * Keep individual words and join adjacent words so names such as "Meta AI",
     * "Le Chat", and "Character.AI" can match their maintained brand token.
     */
    private fun tokenize(value: String): Set<String> {
        val words = Regex("[a-z0-9]+").findAll(value.lowercase()).map { it.value }.toList()
        return buildSet {
            addAll(words)
            words.zipWithNext().forEach { (left, right) -> add(left + right) }
        }
    }
}
