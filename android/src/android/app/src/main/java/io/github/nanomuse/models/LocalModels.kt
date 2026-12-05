package io.github.nanomuse.models

import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage

/**
 * Free on-device models for the chat slot: the idea taken from OGAM
 * (off-grid-ai/OGAM), which runs Qwen 3, Llama 3.2, Gemma 3 and Phi-4
 * on the phone through llama.cpp. This app is Kotlin, so the runtime is
 * Google's MediaPipe LLM Inference API instead (tasks-genai), which runs
 * the same families as `.task` bundles on the phone, GPU accelerated,
 * with no key and no network.
 *
 * Every entry here was verified against the Hugging Face model API on
 * 2026-12-05: the repo exists, the `.task` file named here is listed in
 * it, and the `gated` flag is what the API reports. A model that could
 * not be verified is NOT in this list: Llama 3.2 (the litert-community
 * repo answered 401, so its `.task` build is unconfirmed) and Qwen 3
 * (no official litert-community `.task` build; community builds exist
 * but are not verified here). Qwen 2.5 is the Qwen that ships as a
 * `.task` file. Gemma 3n E4B is left out on purpose: about twice the
 * download and memory of E2B, too heavy for an 8 GB phone with the
 * agent running.
 *
 * Sizes are the download sizes the sources state, display only; the
 * downloader reports the real byte count from the server. RAM is the
 * rough resident cost (weights plus the runtime and KV cache).
 */
object LocalModels {
    /** Which chat template the model was tuned on. */
    enum class Template { GEMMA, QWEN, PHI }

    data class LocalModel(
        val id: String,
        val displayName: String,
        /** Hugging Face repo holding the `.task` file. */
        val repo: String,
        val fileName: String,
        /** Approximate download size, display only. */
        val sizeLabel: String,
        /** Rough resident memory cost, display only. */
        val ramLabel: String,
        /** True when the repo is gated: the person must accept the licence
         * on Hugging Face and the download needs a read token. */
        val gated: Boolean,
        val template: Template,
        /** Total token budget (prompt plus answer) the loaded model gets.
         * Kept conservative: the `ekv1280` builds carry a 1280-token KV
         * cache, so their budget stays under it. */
        val maxTokens: Int,
        /** Context window reported to the picker. */
        val contextWindow: Int,
        val recommended: Boolean = false,
    ) {
        /** The file's direct download link. */
        val downloadUrl: String get() = "https://huggingface.co/$repo/resolve/main/$fileName?download=true"
    }

    val CATALOG: List<LocalModel> = listOf(
        LocalModel(
            id = "qwen2.5-0.5b-instruct",
            displayName = "Qwen2.5 0.5B",
            repo = "litert-community/Qwen2.5-0.5B-Instruct",
            fileName = "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeLabel = "546 MB",
            ramLabel = "about 1 GB",
            gated = false,
            template = Template.QWEN,
            maxTokens = 1024,
            contextWindow = 1024,
            recommended = true,
        ),
        LocalModel(
            id = "qwen2.5-1.5b-instruct",
            displayName = "Qwen2.5 1.5B",
            repo = "litert-community/Qwen2.5-1.5B-Instruct",
            fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeLabel = "1.6 GB",
            ramLabel = "about 2 GB",
            gated = false,
            template = Template.QWEN,
            maxTokens = 1024,
            contextWindow = 1024,
        ),
        LocalModel(
            id = "gemma3-1b-it",
            displayName = "Gemma 3 1B",
            repo = "litert-community/Gemma3-1B-IT",
            fileName = "gemma3-1b-it-int4.task",
            sizeLabel = "555 MB",
            ramLabel = "about 1 GB",
            gated = true,
            template = Template.GEMMA,
            maxTokens = 2048,
            contextWindow = 2048,
        ),
        LocalModel(
            id = "phi-4-mini-instruct",
            displayName = "Phi-4 Mini",
            repo = "litert-community/Phi-4-mini-instruct",
            fileName = "Phi-4-mini-instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeLabel = "4 GB",
            ramLabel = "about 4.5 GB",
            gated = false,
            template = Template.PHI,
            maxTokens = 1024,
            contextWindow = 1024,
        ),
        LocalModel(
            id = "gemma-3n-e2b-it",
            displayName = "Gemma 3n E2B",
            repo = "google/gemma-3n-E2B-it-litert-preview",
            fileName = "gemma-3n-E2B-it-int4.task",
            sizeLabel = "3.1 GB",
            ramLabel = "about 3.5 GB",
            gated = true,
            template = Template.GEMMA,
            maxTokens = 4096,
            contextWindow = 4096,
        ),
    )

    fun byId(id: String): LocalModel? = CATALOG.firstOrNull { it.id == id }

    /**
     * The prompt the model reads: the history rendered in the template the
     * model was tuned on, ending with an open assistant turn. A tool call
     * in the history (from an earlier turn on a cloud model) has no
     * function form on-device, so it is written out as plain text instead
     * of being dropped silently.
     */
    fun formatPrompt(model: LocalModel, systemPrompt: String?, messages: List<LLMMessage>): String {
        val out = StringBuilder()
        fun textOf(m: LLMMessage): String {
            val body = StringBuilder(m.content)
            for (part in m.contentParts) {
                when (part) {
                    is AgentContentPart.Text -> if (part.text != m.content) body.append(part.text)
                    is AgentContentPart.ToolUse -> body.append("\n[called tool: ${part.name}]")
                    is AgentContentPart.ToolResult ->
                        body.append("\n[tool result from ${part.name}: ${part.content.take(500)}]")
                    else -> Unit
                }
            }
            return body.toString()
        }
        when (model.template) {
            Template.GEMMA -> {
                if (!systemPrompt.isNullOrBlank()) out.append("<start_of_turn>user\n").append(systemPrompt.trim()).append("<end_of_turn>\n")
                for (m in messages) {
                    val role = if (m.role == LLMMessage.Role.USER) "user" else "model"
                    out.append("<start_of_turn>").append(role).append("\n").append(textOf(m)).append("<end_of_turn>\n")
                }
                out.append("<start_of_turn>model\n")
            }
            Template.QWEN -> {
                if (!systemPrompt.isNullOrBlank()) out.append("<|im_start|>system\n").append(systemPrompt.trim()).append("<|im_end|>\n")
                for (m in messages) {
                    val role = if (m.role == LLMMessage.Role.USER) "user" else "assistant"
                    out.append("<|im_start|>").append(role).append("\n").append(textOf(m)).append("<|im_end|>\n")
                }
                out.append("<|im_start|>assistant\n")
            }
            Template.PHI -> {
                if (!systemPrompt.isNullOrBlank()) out.append("<|system|>\n").append(systemPrompt.trim()).append("<|end|>\n")
                for (m in messages) {
                    val role = if (m.role == LLMMessage.Role.USER) "user" else "assistant"
                    out.append("<|").append(role).append("|>\n").append(textOf(m)).append("<|end|>\n")
                }
                out.append("<|assistant|>\n")
            }
        }
        return out.toString()
    }
}
