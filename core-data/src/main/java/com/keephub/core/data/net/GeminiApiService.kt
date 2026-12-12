package com.keephub.core.data.net

import com.keephub.core.data.repo.DictionaryLookup
import com.keephub.core.data.repo.LookupSense
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class AiEnrichmentResult(
    val lookup: DictionaryLookup,
    val mnemonic: String? = null
)

@Serializable
data class SemanticEvaluation(
    val isAcceptable: Boolean = false,
    val verdict: String = "INCORRECT", // SYNONYM, TYPO, INCORRECT
    val feedback: String = ""
)

sealed class GeminiTestResult {
    data class Success(val modelUsed: String) : GeminiTestResult()
    data class Failure(val message: String, val statusCode: Int? = null) : GeminiTestResult()
}

class GeminiApiService(
    private val client: OkHttpClient,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }
) {
    companion object {
        val CANDIDATE_MODELS = listOf(
            "gemini-3.5-flash-lite",
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.1-flash-lite",
            "gemini-flash-latest",
            "gemini-4-argon",
            "gemini-2.5-flash-lite"
        )
    }

    @Volatile
    private var workingModel: String = CANDIDATE_MODELS.first()

    @Serializable
    private data class GeminiPart(val text: String)

    @Serializable
    private data class GeminiResponsePart(
        val text: String = "",
        val thought: Boolean = false
    )

    @Serializable
    private data class GeminiContent(val parts: List<GeminiPart>)

    @Serializable
    private data class GeminiGenerationConfig(
        @SerialName("responseMimeType") val responseMimeType: String = "application/json"
    )

    @Serializable
    private data class GeminiRequest(
        val contents: List<GeminiContent>,
        val generationConfig: GeminiGenerationConfig? = null
    )

    @Serializable
    private data class CandidateContent(val parts: List<GeminiResponsePart> = emptyList())

    @Serializable
    private data class Candidate(val content: CandidateContent? = null)

    @Serializable
    private data class GeminiResponse(val candidates: List<Candidate> = emptyList())

    @Serializable
    private data class GeminiApiErrorDetails(
        val code: Int? = null,
        val message: String? = null,
        val status: String? = null
    )

    @Serializable
    private data class GeminiApiErrorEnvelope(
        val error: GeminiApiErrorDetails? = null
    )

    @Serializable
    data class AiSenseSchema(
        val pos: String? = null,
        val definition: String = "",
        val examples: List<String> = emptyList(),
        val synonyms: List<String> = emptyList(),
        val antonyms: List<String> = emptyList()
    )

    @Serializable
    data class AiWordSchema(
        val ipa: String? = null,
        val mnemonic: String? = null,
        val senses: List<AiSenseSchema> = emptyList()
    )

    fun sanitizeApiKey(key: String): String =
        key.trim().removeSurrounding("\"").removeSurrounding("'").trim()

    private sealed class RawCallResult {
        data class Success(val text: String) : RawCallResult()
        data class HttpError(val code: Int, val errorBody: String?) : RawCallResult()
        data class NetworkError(val exception: Exception) : RawCallResult()
    }

    private fun executeGeminiRaw(
        apiKey: String,
        model: String,
        prompt: String,
        jsonMime: Boolean
    ): RawCallResult {
        return try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val payload = GeminiRequest(
                contents = listOf(GeminiContent(parts = listOf(GeminiPart(prompt)))),
                generationConfig = if (jsonMime) GeminiGenerationConfig("application/json") else null
            )
            val media = "application/json; charset=utf-8".toMediaType()
            val reqBody = json.encodeToString(GeminiRequest.serializer(), payload).toRequestBody(media)
            val req = Request.Builder()
                .url(url)
                .addHeader("x-goog-api-key", apiKey)
                .post(reqBody)
                .build()

            client.newCall(req).execute().use { resp ->
                val bodyString = resp.body.string()
                if (!resp.isSuccessful) {
                    return RawCallResult.HttpError(resp.code, bodyString)
                }
                val geminiResp = json.decodeFromString<GeminiResponse>(bodyString)
                val parts = geminiResp.candidates.firstOrNull()?.content?.parts.orEmpty()
                val contentParts = parts.filter { !it.thought && it.text.isNotBlank() }
                    .ifEmpty { parts.filter { it.text.isNotBlank() } }
                val text = contentParts.joinToString("") { it.text }.trim()
                if (text.isNotBlank()) {
                    RawCallResult.Success(text)
                } else {
                    RawCallResult.HttpError(resp.code, "Empty candidate content in Gemini response")
                }
            }
        } catch (e: Exception) {
            RawCallResult.NetworkError(e)
        }
    }

    private fun formatHttpError(code: Int, errorBody: String?): String {
        val rawMsg = errorBody?.let { extractErrorMessage(it) }
        if (!rawMsg.isNullOrBlank()) {
            val cleanMsg = rawMsg.lines().firstOrNull()?.take(140) ?: rawMsg.take(140)
            return "Gemini error (HTTP $code): $cleanMsg"
        }
        return when (code) {
            400 -> "Invalid request or API key format (HTTP 400)."
            401 -> "Unauthorized: API key is invalid or expired (HTTP 401)."
            403 -> "Access forbidden: Check API key permissions in Google AI Studio (HTTP 403)."
            404 -> "Model not supported for this API key tier (HTTP 404)."
            429 -> "Rate limit or quota exceeded (HTTP 429). Please wait a moment."
            in 500..599 -> "Google Gemini server error (HTTP $code). Please try again later."
            else -> "Connection failed with HTTP $code."
        }
    }

    private fun extractErrorMessage(body: String): String? {
        return try {
            val envelope = json.decodeFromString<GeminiApiErrorEnvelope>(body)
            envelope.error?.message?.trim()?.ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun callGemini(apiKey: String, prompt: String, jsonMime: Boolean): String? = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isBlank()) return@withContext null

        val modelsToTry = listOf(workingModel) + (CANDIDATE_MODELS - workingModel)
        for (model in modelsToTry) {
            when (val result = executeGeminiRaw(cleanKey, model, prompt, jsonMime)) {
                is RawCallResult.Success -> {
                    workingModel = model
                    return@withContext result.text
                }
                is RawCallResult.HttpError -> {
                    if (result.code == 404) {
                        continue // Model not found in this account, try next candidate
                    } else {
                        return@withContext null
                    }
                }
                is RawCallResult.NetworkError -> {
                    return@withContext null
                }
            }
        }
        null
    }

    /**
     * Performs a detailed connectivity test against Gemini, trying candidate models and
     * returning specific, human-readable diagnostics on failure.
     */
    suspend fun testConnectionDetailed(apiKey: String): GeminiTestResult = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isBlank()) {
            return@withContext GeminiTestResult.Failure("API key cannot be empty.")
        }

        val modelsToTry = listOf(workingModel) + (CANDIDATE_MODELS - workingModel)
        var lastError: GeminiTestResult.Failure? = null

        for (model in modelsToTry) {
            val result = executeGeminiRaw(cleanKey, model, "Reply with 'OK' in one word.", jsonMime = false)
            when (result) {
                is RawCallResult.Success -> {
                    workingModel = model
                    return@withContext GeminiTestResult.Success(modelUsed = model)
                }
                is RawCallResult.HttpError -> {
                    if (result.code == 404) {
                        lastError = GeminiTestResult.Failure(
                            message = "Model $model not available (HTTP 404). Trying next...",
                            statusCode = 404
                        )
                        continue
                    } else {
                        val readable = formatHttpError(result.code, result.errorBody)
                        return@withContext GeminiTestResult.Failure(readable, statusCode = result.code)
                    }
                }
                is RawCallResult.NetworkError -> {
                    return@withContext GeminiTestResult.Failure(
                        "Network error: Unable to reach Google servers (${result.exception.localizedMessage ?: "check connection"})."
                    )
                }
            }
        }

        lastError ?: GeminiTestResult.Failure("Failed to connect to any Gemini model.")
    }

    /**
     * Pings Gemini with a minimal prompt to verify API key validity.
     */
    suspend fun testConnection(apiKey: String): Boolean =
        testConnectionDetailed(apiKey) is GeminiTestResult.Success

    /**
     * Enriches a vocabulary term with context-aware senses, mnemonic, and modern examples.
     * When [dictionaryData] is provided, the LLM refines the fetched dictionary meanings
     * while preserving all distinct senses, parts of speech, synonyms, and antonyms.
     */
    suspend fun enrichWord(
        apiKey: String,
        term: String,
        contextSentence: String? = null,
        baseLang: String = "en",
        dictionaryData: DictionaryLookup? = null
    ): AiEnrichmentResult? = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isBlank() || term.isBlank()) return@withContext null
        try {
            val prompt = buildPrompt(term, contextSentence, baseLang, dictionaryData)
            val rawText = callGemini(cleanKey, prompt, jsonMime = true) ?: return@withContext null

            val cleanJson = rawText
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val parsed = json.decodeFromString<AiWordSchema>(cleanJson)
            if (parsed.senses.isEmpty()) return@withContext null

            val resolvedIpa = parsed.ipa?.takeIf { it.isNotBlank() } ?: dictionaryData?.ipa
            val dictAudioUrls = dictionaryData?.senses?.flatMap { it.audioUrls }?.distinct().orEmpty()

            val senses = parsed.senses.map { s ->
                LookupSense(
                    pos = s.pos,
                    definition = s.definition,
                    ipa = resolvedIpa,
                    examples = s.examples,
                    synonyms = s.synonyms,
                    antonyms = s.antonyms,
                    audioUrls = dictAudioUrls
                )
            }

            AiEnrichmentResult(
                lookup = DictionaryLookup(senses = senses, ipa = resolvedIpa),
                mnemonic = parsed.mnemonic
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Explains why a user's answer was incorrect in 2-3 concise, encouraging sentences.
     */
    suspend fun explainMistake(
        apiKey: String,
        term: String,
        definition: String,
        userAnswer: String,
        contextSentence: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isBlank()) return@withContext null
        val contextPart = if (!contextSentence.isNullOrBlank()) "Question Context: \"$contextSentence\"\n" else ""
        val prompt = """
            You are an expert language learning tutor.
            Target Word: "$term"
            Correct Definition: "$definition"
            ${contextPart}Student Answer: "$userAnswer"

            In 2 to 3 concise, friendly, and instructive sentences:
            1. Explain why "$term" is the correct answer.
            2. Explain why "$userAnswer" does not fit or how its meaning differs.
            3. Provide a quick tip or mnemonic to remember the difference.
            Do not output conversational filler. Give only the explanation.
        """.trimIndent()
        callGemini(cleanKey, prompt, jsonMime = false)
    }

    /**
     * Evaluates whether a typed answer is an acceptable synonym or minor typo.
     */
    suspend fun evaluateSemanticAnswer(
        apiKey: String,
        targetTerm: String,
        targetDefinition: String,
        userTyped: String
    ): SemanticEvaluation? = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isBlank()) return@withContext null
        val prompt = """
            You are an intelligent language quiz grader.
            Target Word: "$targetTerm"
            Target Meaning: "$targetDefinition"
            Student Typed: "$userTyped"

            Determine whether the student's input should be accepted:
            - Accept as SYNONYM if it is a legitimate synonym fitting the meaning.
            - Accept as TYPO if it is clearly the target word with 1-2 minor misspellings.
            - Reject as INCORRECT if it is wrong, unrelated, or an antonym.

            Output strict JSON matching:
            {
              "isAcceptable": true | false,
              "verdict": "SYNONYM" | "TYPO" | "INCORRECT",
              "feedback": "Concise 1-sentence note for the student"
            }
        """.trimIndent()

        try {
            val raw = callGemini(cleanKey, prompt, jsonMime = true) ?: return@withContext null
            val clean = raw
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            json.decodeFromString<SemanticEvaluation>(clean)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Generates a cohesive story incorporating all given vocabulary terms.
     */
    suspend fun generateStory(
        apiKey: String,
        words: List<String>
    ): String? = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(apiKey)
        val distinctWords = words.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (cleanKey.isBlank() || distinctWords.isEmpty()) return@withContext null

        val wordList = distinctWords.joinToString(", ")
        val minLength = (distinctWords.size * 12).coerceIn(100, 400)
        val maxLength = (distinctWords.size * 20).coerceIn(150, 650)
        val prompt = """
            You are a creative writer and language learning coach.
            Write an engaging, cohesive, modern story ($minLength-$maxLength words) that naturally uses EVERY SINGLE ONE of these ${distinctWords.size} vocabulary words: [$wordList].

            Guidelines:
            - You MUST include all ${distinctWords.size} target vocabulary words listed above without skipping or omitting any.
            - Format each target vocabulary word in **bold** (e.g. **ephemeral**).
            - Keep the tone entertaining, clear, and easy to follow (CEFR B2).
            - End with a single-sentence takeaway or moral.
            Output only the story text and moral.
        """.trimIndent()
        val initialStory = callGemini(cleanKey, prompt, jsonMime = false) ?: return@withContext null

        val missing = findMissingStoryWords(initialStory, distinctWords)
        if (missing.isEmpty()) return@withContext initialStory

        val revisionPrompt = """
            You wrote this vocabulary story:
            "$initialStory"

            It missed the following required target vocabulary words: [${missing.joinToString(", ")}].
            Rewrite and expand the story smoothly so that EVERY SINGLE ONE of the ${distinctWords.size} target vocabulary words ([$wordList]) is naturally used in the text and formatted in **bold**.
            Keep the engaging tone and single-sentence takeaway/moral at the end. Output only the complete updated story and moral.
        """.trimIndent()
        val revised = callGemini(cleanKey, revisionPrompt, jsonMime = false)
        if (!revised.isNullOrBlank()) revised else initialStory
    }

    internal fun findMissingStoryWords(story: String, targetWords: List<String>): List<String> {
        val lowerStory = story.lowercase()
        return targetWords.filter { word ->
            val clean = word.trim().lowercase()
            if (clean.isBlank()) return@filter false
            val stem = if (clean.length >= 5) clean.dropLast(1) else clean
            !lowerStory.contains(clean) && !lowerStory.contains(stem)
        }
    }

    @Serializable
    data class AiDailyWordSchema(
        val term: String,
        val pos: String = "adjective",
        val ipa: String = "",
        val definition: String = "",
        val example: String = "",
        val mnemonic: String = ""
    )

    @Serializable
    data class AiDailyWordsResponse(
        val words: List<AiDailyWordSchema> = emptyList()
    )

    /**
     * Dynamically generates 5 distinct, high-value vocabulary words for the given CEFR level.
     */
    suspend fun generateDailyWords(
        apiKey: String,
        level: String,
        excludedTerms: List<String> = emptyList()
    ): List<AiDailyWordSchema>? = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isBlank()) return@withContext null

        val normalizedExcluded = excludedTerms
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .takeLast(120)
        val excludedClause = if (normalizedExcluded.isNotEmpty()) {
            "Avoid repeating any of these words that were already shown or saved by the user: [${normalizedExcluded.joinToString(", ")}]."
        } else ""

        val prompt = """
            You are an expert language learning curriculum designer and English lexicographer.
            Generate exactly 5 distinct, practical, high-value vocabulary words for an English learner at the "$level" proficiency level.
            $excludedClause

            Requirements:
            1. term: Single English headword in lowercase (e.g. "resilient", "allocate", "curious").
            2. pos: All applicable parts of speech for this word in contemporary English. If it can function as multiple types, list all applicable types separated by commas (e.g. "adjective, verb", "noun, verb", "verb, noun").
            3. ipa: Accurate International Phonetic Alphabet pronunciation (e.g. "/rɪˈzɪliənt/").
            4. definition: Clear, concise learner-friendly definition in plain English.
            5. example: A natural, contemporary example sentence demonstrating the word in context.
            6. mnemonic: A memorable 1-sentence mnemonic, memory tip, or etymological hook to help remember it.

            Output strict JSON matching this exact schema:
            {
              "words": [
                {
                  "term": "string",
                  "pos": "verb, noun | adjective, verb | noun | ...",
                  "ipa": "/.../",
                  "definition": "string",
                  "example": "string",
                  "mnemonic": "string"
                }
              ]
            }
        """.trimIndent()

        try {
            val raw = callGemini(cleanKey, prompt, jsonMime = true) ?: return@withContext null
            val clean = raw
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val parsed = json.decodeFromString<AiDailyWordsResponse>(clean)
            if (parsed.words.size >= 5) {
                parsed.words.take(5)
            } else null
        } catch (_: Exception) {
            null
        }
    }

    fun buildPrompt(
        term: String,
        contextSentence: String?,
        baseLang: String,
        dictionaryData: DictionaryLookup? = null
    ): String {
        val contextClause = if (!contextSentence.isNullOrBlank()) {
            "The learner encountered this word in this sentence: \"$contextSentence\". Prioritize this context first while keeping other valid senses."
        } else {
            "Provide clear, useful contemporary senses for language learners."
        }

        val dictSenses = dictionaryData?.senses.orEmpty().take(15)
        val dictionaryClause = if (dictSenses.isNotEmpty()) {
            val formattedEntries = dictSenses.mapIndexed { idx, s ->
                val parts = buildList {
                    add("${idx + 1}. [${s.pos ?: "unknown"}] ${s.definition}")
                    if (s.examples.isNotEmpty()) add("Examples: ${s.examples.joinToString(" | ")}")
                    if (s.synonyms.isNotEmpty()) add("Synonyms: ${s.synonyms.distinct().take(8).joinToString(", ")}")
                    if (s.antonyms.isNotEmpty()) add("Antonyms: ${s.antonyms.distinct().take(8).joinToString(", ")}")
                }
                parts.joinToString("\n   ")
            }.joinToString("\n")
            """

            Source Dictionary Data (IPA: ${dictionaryData?.ipa ?: "N/A"}):
            $formattedEntries

            Refinement Instructions:
            - Use the Source Dictionary Data above as your factual basis.
            - Refine the wording to be clear and learner-friendly while PRESERVING all distinct meanings and parts of speech from the dictionary entries (do not collapse multiple distinct meanings into only one).
            - Ensure every sense has 1-2 natural, contemporary example sentences (retaining or improving dictionary examples).
            - Preserve relevant synonyms and antonyms from the dictionary data and supplement where helpful.
            """.trimIndent()
        } else {
            """

            No entry was found in the fallback dictionary API. Provide all primary contemporary meanings and parts of speech (if the word functions as multiple parts of speech, include separate senses for each).
            """.trimIndent()
        }

        return """
            You are an expert lexicographer and language learning tutor.
            Analyze the vocabulary word: "$term" (language: $baseLang).
            $contextClause
            $dictionaryClause

            Output strict JSON matching this exact schema:
            {
              "ipa": "/IPA phonetic transcription/",
              "mnemonic": "A short, memorable 1-sentence mnemonic or etymology anchor to help remember the word",
              "senses": [
                {
                  "pos": "verb | noun | adjective | adverb | ...",
                  "definition": "Clear, concise learner-friendly definition in plain English",
                  "examples": [
                    "A natural, contemporary example sentence.",
                    "A second example showing different usage context."
                  ],
                  "synonyms": ["synonym1", "synonym2"],
                  "antonyms": ["antonym1"]
                }
              ]
            }
        """.trimIndent()
    }
}
