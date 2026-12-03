package app.postbuddy.ai

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.Closeable
import java.io.File

/** Womit das Modell rechnet. */
enum class AiBackend { GPU, CPU }

/** Ergebnis einer Bewertung inkl. Rohantwort (zur Fehlersuche). */
data class AiEvaluation(val output: AiOutput, val raw: String, val durationMs: Long)

/**
 * Dünne Hülle um LiteRT-LM. Laden dauert einige Sekunden und belegt
 * 1–3 GB RAM → pro Analyse-Lauf einmal öffnen, am Ende schließen.
 * Nie auf dem Main-Thread aufrufen.
 */
class VisionModel private constructor(
    private val engine: Engine,
    val backend: AiBackend,
) : Closeable {

    /** Wird abgeschaltet, falls die Laufzeit die erzwungene JSON-Ausgabe nicht kann. */
    private var useResponseFormat = true

    fun evaluate(jpeg: ByteArray, language: CaptionLanguage): AiEvaluation {
        val start = System.currentTimeMillis()
        val raw = try {
            ask(jpeg, language, useResponseFormat)
        } catch (e: Exception) {
            if (!useResponseFormat) throw e
            // Ältere/abweichende Laufzeiten: ohne Schema erneut versuchen.
            useResponseFormat = false
            ask(jpeg, language, false)
        }
        val output = try {
            AiPrompt.parse(raw)
        } catch (e: AiParseException) {
            throw AiParseException("${e.message}: ${raw.take(200)}")
        }
        return AiEvaluation(output, raw, System.currentTimeMillis() - start)
    }

    private fun ask(jpeg: ByteArray, language: CaptionLanguage, withSchema: Boolean): String {
        val config = ConversationConfig(
            systemInstruction = Contents.of(AiPrompt.SYSTEM),
            // Niedrige Temperatur: stabile Noten; feste Seed: reproduzierbar.
            samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.4, seed = 42),
            maxOutputToken = MAX_OUTPUT_TOKENS,
            thinkingConfig = ThinkingConfig(false),
            enableResponseFormat = withSchema,
        )
        engine.createConversation(config).use { conversation ->
            val contents = Contents.of(Content.ImageBytes(jpeg), Content.Text(AiPrompt.user(language)))
            val reply = if (withSchema) {
                conversation.sendMessage(contents, responseFormat = ResponseFormat.json(AiPrompt.SCHEMA))
            } else {
                conversation.sendMessage(contents)
            }
            return reply.text()
        }
    }

    /**
     * Reine Textanfrage (ohne Bild), z. B. Post-Captions aus den
     * Bildbeschreibungen. Etwas höhere Temperatur: Texte sollen lebendig sein.
     */
    fun generateText(system: String, prompt: String, schema: String): Pair<String, Long> {
        val start = System.currentTimeMillis()
        fun run(withSchema: Boolean): String {
            val config = ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.8, seed = 7),
                maxOutputToken = MAX_TEXT_OUTPUT_TOKENS,
                thinkingConfig = ThinkingConfig(false),
                enableResponseFormat = withSchema,
            )
            engine.createConversation(config).use { conversation ->
                val contents = Contents.of(Content.Text(prompt))
                val reply = if (withSchema) {
                    conversation.sendMessage(contents, responseFormat = ResponseFormat.json(schema))
                } else {
                    conversation.sendMessage(contents)
                }
                return reply.text()
            }
        }
        val raw = try {
            run(useResponseFormat)
        } catch (e: Exception) {
            if (!useResponseFormat) throw e
            useResponseFormat = false
            run(false)
        }
        return raw to System.currentTimeMillis() - start
    }

    override fun close() = engine.close()

    companion object {
        const val MAX_OUTPUT_TOKENS = 600
        const val MAX_TEXT_OUTPUT_TOKENS = 700
        private const val MAX_TOKENS = 2048

        /** Lädt das Modell auf dem gewünschten Rechenwerk (wirft bei Fehlern). */
        fun open(modelFile: File, cacheDir: File, backend: AiBackend): VisionModel {
            val b = when (backend) {
                AiBackend.GPU -> Backend.GPU()
                AiBackend.CPU -> Backend.CPU()
            }
            val engine = Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = b,
                    visionBackend = b,
                    maxNumTokens = MAX_TOKENS,
                    maxNumImages = 1,
                    cacheDir = cacheDir.absolutePath,
                ),
            )
            try {
                engine.initialize()
            } catch (e: Throwable) {
                runCatching { engine.close() }
                throw e
            }
            return VisionModel(engine, backend)
        }

        private fun Message.text(): String =
            contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
    }
}
