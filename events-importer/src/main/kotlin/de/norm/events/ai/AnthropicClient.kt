package de.norm.events.ai

import com.anthropic.models.messages.OutputConfig
import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.composite.CompositeMeterRegistry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.springframework.ai.anthropic.AnthropicChatModel
import org.springframework.ai.anthropic.AnthropicChatOptions
import org.springframework.ai.chat.messages.SystemMessage
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.ai.chat.metadata.Usage
import org.springframework.ai.chat.model.ChatResponse
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.ai.content.Media
import java.time.Duration

/** What one caller sets on its model. Each caller reads these from its own properties (ADR-041 rule 2). */
data class AnthropicSettings(
    val apiKey: String,
    val model: String,
    val timeout: Duration,
    val maxRetries: Int,
    val maxTokens: Int,
    /** How much the model thinks before it answers. */
    val effort: ModelEffort = ModelEffort.NONE
)

/** The effort levels a caller may set. Thinking counts against `maxTokens`, so a higher level needs a higher cap. */
enum class ModelEffort(
    internal val wire: OutputConfig.Effort?
) {
    /** Sends no effort, which a model without effort levels such as Haiku 4.5 needs: it answers a 400 to any level. */
    NONE(null),
    LOW(OutputConfig.Effort.LOW),
    MEDIUM(OutputConfig.Effort.MEDIUM),
    HIGH(OutputConfig.Effort.HIGH)
}

/** The tokens one model call was billed for, as the response reports them. */
data class TokenUsage(
    val input: Long,
    val output: Long
) {
    val total: Long get() = input + output

    companion object {
        val NONE = TokenUsage(0, 0)
    }
}

/**
 * The model's answer to one call.
 *
 * [text] is null on a refusal or an empty answer. [refused] tells the two apart, so the caller can say which
 * request the model declined. [truncated] means the answer stopped at `maxTokens`, so [text] is incomplete.
 */
data class AnthropicReply(
    val text: String?,
    val refused: Boolean,
    val usage: TokenUsage,
    val truncated: Boolean = false
)

/**
 * One Spring AI Anthropic model with one caller's settings, and the one call body every caller shares.
 *
 * No temperature: the Anthropic API version Spring AI sends does not support one, so two runs can word an answer differently.
 * A caller builds its own client inside its own bean, so a missing key or a disabled feature builds nothing.
 */
class AnthropicClient(
    /** Which caller this is, such as `translation`. It tags the client's meters, so two callers never share one. */
    private val role: String,
    settings: AnthropicSettings,
    /** The importer's own registry, so token use and latency land beside every other meter (ADR-015). */
    meterRegistry: MeterRegistry,
    private val ioDispatcher: CoroutineDispatcher,
    baseUrl: String = DEFAULT_BASE_URL
) {
    private val chatOptions =
        AnthropicChatOptions
            .builder()
            .baseUrl(baseUrl)
            .apiKey(settings.apiKey)
            .timeout(settings.timeout)
            .maxRetries(settings.maxRetries)
            .model(settings.model)
            .maxTokens(settings.maxTokens)
            .apply { settings.effort.wire?.let { effort(it) } }
            .build()

    private val chatModel =
        AnthropicChatModel
            .builder()
            .options(chatOptions)
            .meterRegistry(taggedWith(role, meterRegistry))
            .build()

    /**
     * On an IO thread, because Spring AI's `call` blocks and the importer runs on a Netty event loop (ADR-001).
     *
     * A safety classifier declines with a finish reason rather than an error, so the text is read only after
     * that check. A failed call throws, and the caller decides what a failure means.
     */
    suspend fun call(
        system: String,
        user: String,
        media: List<Media> = emptyList()
    ): AnthropicReply =
        withContext(ioDispatcher) {
            val userMessage =
                UserMessage
                    .builder()
                    .text(user)
                    .media(media)
                    .build()
            val response = chatModel.call(Prompt(listOf(SystemMessage(system), userMessage), chatOptions))
            val finishReason = response.result?.metadata?.finishReason
            val refused = finishReason.equals(REFUSAL, ignoreCase = true)
            val truncated = finishReason.equals(MAX_TOKENS, ignoreCase = true)
            val text =
                if (refused) {
                    null
                } else {
                    response.result
                        ?.output
                        ?.text
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                }
            val usage = usageOf(response)
            if (truncated) logger.warn { "The $role answer stopped at the output limit after ${usage.output} tokens" }
            AnthropicReply(text, refused, usage, truncated)
        }

    /**
     * A view of [registry] that adds the role tag to every meter registered through it.
     *
     * Spring AI tags the pool gauges only with `client.kind`, and it resets any tag a customizer sets. Without the
     * role, a second caller's gauges collide with the first one's and Micrometer drops them.
     */
    private fun taggedWith(
        role: String,
        registry: MeterRegistry
    ): MeterRegistry =
        CompositeMeterRegistry().apply {
            config().commonTags(ROLE_TAG, role)
            add(registry)
        }

    private fun usageOf(response: ChatResponse): TokenUsage {
        // Typed nullable, because the Java getters promise a value that a mocked response can lack.
        val usage: Usage? = response.metadata.usage
        return TokenUsage(usage?.promptTokens?.toLong() ?: 0, usage?.completionTokens?.toLong() ?: 0)
    }

    companion object {
        private val logger = KotlinLogging.logger {}

        /** The tag that tells the callers' OkHttp pool gauges apart (#3316). */
        const val ROLE_TAG = "client.role"

        const val DEFAULT_BASE_URL = "https://api.anthropic.com"

        /** What Anthropic reports when a safety classifier declines the request. */
        private const val REFUSAL = "refusal"

        /** What Anthropic reports when the answer, thinking included, reached `max_tokens`. */
        private const val MAX_TOKENS = "max_tokens"
    }
}
