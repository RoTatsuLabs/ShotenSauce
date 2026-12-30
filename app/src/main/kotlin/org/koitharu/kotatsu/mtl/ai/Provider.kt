package org.koitharu.kotatsu.mtl.ai

/**
 * The services Lemon MTL can translate with.
 *
 * OpenAI-compatible providers all share [ChatTranslator]: only the base URL,
 * the key and the model differ. Gemini keeps its native client, DeepL has its
 * own endpoint, and "Custom" lets the user point at any OpenAI-compatible
 * server (Ollama, LM Studio, a self-hosted gateway).
 */
enum class Provider(
    val id: String,
    val label: String,
    val kind: Kind,
    val baseUrl: String,
    val defaultModel: String,
    val keyHint: String = "",
) {
    GEMINI(
        "gemini", "Google Gemini", Kind.GEMINI,
        "https://generativelanguage.googleapis.com/v1beta", "gemini-2.0-flash", "AIza…",
    ),
    OPENAI("openai", "OpenAI", Kind.OPENAI, "https://api.openai.com/v1", "gpt-4o-mini", "sk-…"),
    DEEPSEEK("deepseek", "DeepSeek", Kind.OPENAI, "https://api.deepseek.com/v1", "deepseek-chat", "sk-…"),
    OPENROUTER(
        "openrouter", "OpenRouter", Kind.OPENAI, "https://openrouter.ai/api/v1",
        "openai/gpt-4o-mini", "sk-or-…",
    ),
    GROQ(
        "groq", "Groq", Kind.OPENAI, "https://api.groq.com/openai/v1",
        "llama-3.3-70b-versatile", "gsk_…",
    ),
    MISTRAL("mistral", "Mistral AI", Kind.OPENAI, "https://api.mistral.ai/v1", "mistral-large-latest", "…"),
    XAI("xai", "xAI (Grok)", Kind.OPENAI, "https://api.x.ai/v1", "grok-2-latest", "xai-…"),
    TOGETHER(
        "together", "Together AI", Kind.OPENAI, "https://api.together.xyz/v1",
        "meta-llama/Llama-3.3-70B-Instruct-Turbo", "…",
    ),
    OPENCODE_GO(
        "opencode-go", "OpenCode Go", Kind.OPENAI, "https://opencode.ai/zen/go/v1",
        "deepseek-v4.1-flash", "oc_sk_…",
    ),
    DEEPL("deepl", "DeepL", Kind.DEEPL, "https://api-free.deepl.com/v2", "", "…:fx"),
    CUSTOM("custom", "Custom endpoint", Kind.OPENAI, "", "", ""),
    GOOGLE("google", "Google Translate (no key)", Kind.GOOGLE, "", "", ""),
    MLKIT("mlkit", "On-device (Google ML Kit, no key)", Kind.MLKIT, "", "", ""),
    ;

    enum class Kind { GEMINI, OPENAI, DEEPL, GOOGLE, MLKIT }

    /** DeepL, Google Translate and the on-device translator take no model; the chat providers do. */
    val needsModel: Boolean get() = kind == Kind.GEMINI || kind == Kind.OPENAI

    /** Google Translate and the on-device translator have no account. */
    val needsKey: Boolean get() = kind != Kind.MLKIT && kind != Kind.GOOGLE

    /** Only the chat providers read instructions, so only they get the previous page as context. */
    val understandsInstructions: Boolean get() = kind == Kind.GEMINI || kind == Kind.OPENAI

    val needsBaseUrl: Boolean get() = this == CUSTOM

    companion object {
        fun from(id: String): Provider = entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

/**
 * A pasted credential as it should be used: no line breaks or other control
 * characters and no outer space. A key copied from a console often carries a
 * `\r` or a newline where the page wrapped, and an HTTP header rejects it with
 * "Unexpected char 0x0d in header value" before the request is even sent.
 */
fun String.cleanCredential(): String = filterNot { it.isISOControl() }.trim()
