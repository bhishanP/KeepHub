package com.keephub.core.data.daily

import com.keephub.core.data.net.GeminiApiService
import com.keephub.core.data.repo.WordRepository
import com.keephub.core.data.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

data class DailyWordItem(
    val word: LeveledWord,
    val isEnrolled: Boolean,
    val wordId: Long? = null
)

@Singleton
class DailyWordsManager @Inject constructor(
    private val repo: WordRepository,
    private val settings: SettingsStore,
    private val gemini: GeminiApiService
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    private val resolveMutex = Mutex()

    fun observeSelectedLevel(): Flow<VocabularyLevel> {
        return settings.dailyWordsLevel.map { VocabularyLevel.fromCode(it) }
    }

    suspend fun setLevel(level: VocabularyLevel) {
        settings.setDailyWordsLevel(level.code)
    }

    /**
     * Resolves today's 5 words:
     * - Returns today's cached set for `(date, level)` if already resolved, ensuring stability across the day.
     * - Excludes ALL previously shown daily suggestions (even if declined) and saved vocabulary terms.
     * - If AI is ON: Generates dynamically with Gemini, filtering any accidental repeats and backfilling if needed.
     * - If AI is OFF or call fails: Selects unseen words from the curated offline bank, performing a controlled
     *   per-level refresh only when that level's pool of eligible words is exhausted.
     * - Persists every presented word into the suggestion history.
     */
    suspend fun resolveWordsForDate(
        level: VocabularyLevel,
        date: LocalDate = LocalDate.now()
    ): List<LeveledWord> = withContext(Dispatchers.IO) {
        resolveMutex.withLock {
            val cachedDate = settings.aiDailyWordsDate.first()
            val cachedLevel = settings.aiDailyWordsLevel.first()
            val cachedJson = settings.aiDailyWordsCache.first()

            // Return today's cached words if already resolved for this date and level
            if (cachedDate == date.toString() && cachedLevel == level.code && cachedJson.isNotBlank()) {
                val cached = runCatching {
                    json.decodeFromString<List<LeveledWord>>(cachedJson)
                }.getOrNull()
                if (!cached.isNullOrEmpty() && cached.size >= 5) {
                    val result = cached.take(5)
                    recordShownTermsLocked(result.map { it.term })
                    return@withLock result
                }
            }

            val shownHistory = getShownTermsLocked()
            val savedTerms = runCatching {
                repo.observeAll().first().map { it.normalizedTerm.trim().lowercase() }
            }.getOrDefault(emptyList())
            val savedSet = savedTerms.filter { it.isNotBlank() }.toSet()
            val excludedSet = (shownHistory + savedSet).toSet()

            val apiKey = settings.geminiApiKey.first()
            var finalWords: List<LeveledWord> = emptyList()
            var isAi = false
            var termsToClearOnRefresh: Set<String> = emptySet()

            if (apiKey.isNotBlank()) {
                val aiWords = runCatching {
                    gemini.generateDailyWords(
                        apiKey = apiKey,
                        level = "${level.displayName} (${level.cefr})",
                        excludedTerms = (shownHistory + savedTerms).distinct()
                    )
                }.getOrNull()

                if (!aiWords.isNullOrEmpty()) {
                    val seenInBatch = mutableSetOf<String>()
                    val uniqueUnseen = aiWords.mapNotNull { item ->
                        val norm = item.term.lowercase().trim()
                        if (norm.isBlank() || norm in excludedSet || !seenInBatch.add(norm)) {
                            null
                        } else {
                            LeveledWord(
                                term = norm,
                                pos = item.pos.lowercase().trim(),
                                ipa = item.ipa.trim(),
                                definition = item.definition.trim(),
                                example = item.example.trim(),
                                mnemonic = item.mnemonic.trim(),
                                level = level
                            )
                        }
                    }.take(5)

                    if (uniqueUnseen.size >= 5) {
                        finalWords = uniqueUnseen
                        isAi = true
                    } else if (uniqueUnseen.isNotEmpty()) {
                        val needed = 5 - uniqueUnseen.size
                        val backfill = DailyWordBank.selectWordsForDate(
                            level = level,
                            date = date,
                            excludedTerms = excludedSet + uniqueUnseen.map { it.term },
                            savedTerms = savedSet,
                            shownOrder = shownHistory,
                            count = needed
                        )
                        if (backfill.poolExhausted) {
                            termsToClearOnRefresh = DailyWordBank.words[level].orEmpty()
                                .map { it.term.lowercase() }
                                .toSet()
                        }
                        finalWords = uniqueUnseen + backfill.words
                        isAi = true
                    }
                }
            }

            if (finalWords.isEmpty()) {
                val selection = DailyWordBank.selectWordsForDate(
                    level = level,
                    date = date,
                    excludedTerms = excludedSet,
                    savedTerms = savedSet,
                    shownOrder = shownHistory,
                    count = 5
                )
                finalWords = selection.words
                isAi = false
                if (selection.poolExhausted) {
                    termsToClearOnRefresh = DailyWordBank.words[level].orEmpty()
                        .map { it.term.lowercase() }
                        .toSet()
                }
            }

            if (finalWords.isNotEmpty()) {
                val serialized = json.encodeToString(finalWords)
                settings.setAiDailyWords(serialized, date.toString(), level.code, isAi = isAi)
                recordShownTermsLocked(
                    terms = finalWords.map { it.term },
                    termsToClearBeforeRecording = termsToClearOnRefresh
                )
            }
            finalWords
        }
    }

    private suspend fun getShownTermsLocked(): List<String> {
        val raw = settings.shownDailyWordTermsJson.first()
        return runCatching {
            json.decodeFromString<List<String>>(raw)
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
        }.getOrDefault(emptyList())
    }

    private suspend fun recordShownTermsLocked(
        terms: List<String>,
        termsToClearBeforeRecording: Set<String> = emptySet()
    ) {
        val normalizedNew = terms.map { it.trim().lowercase() }.filter { it.isNotBlank() }
        if (normalizedNew.isEmpty() && termsToClearBeforeRecording.isEmpty()) return

        val current = getShownTermsLocked()
        val base = if (termsToClearBeforeRecording.isNotEmpty()) {
            current.filter { it !in termsToClearBeforeRecording }
        } else {
            current
        }
        val merged = (base + normalizedNew).distinct().takeLast(MAX_SHOWN_HISTORY)
        if (merged != current) {
            settings.setShownDailyWordTermsJson(json.encodeToString(merged))
        }
    }

    suspend fun getShownSuggestionHistory(): List<String> = withContext(Dispatchers.IO) {
        resolveMutex.withLock { getShownTermsLocked() }
    }

    suspend fun isAiGeneratedForToday(
        level: VocabularyLevel,
        date: LocalDate = LocalDate.now()
    ): Boolean = withContext(Dispatchers.IO) {
        val apiKey = settings.geminiApiKey.first()
        if (apiKey.isBlank()) return@withContext false
        val cachedDate = settings.aiDailyWordsDate.first()
        val cachedLevel = settings.aiDailyWordsLevel.first()
        val cachedJson = settings.aiDailyWordsCache.first()
        val isAi = settings.dailyWordsCacheIsAi.first()
        isAi && cachedDate == date.toString() && cachedLevel == level.code && cachedJson.isNotBlank()
    }

    /**
     * Retrieves the 5 words for a given date and level, checking whether each word
     * is currently enrolled in the user's vocabulary.
     */
    suspend fun getDailyWords(
        date: LocalDate = LocalDate.now(),
        levelOverride: VocabularyLevel? = null
    ): List<DailyWordItem> = withContext(Dispatchers.IO) {
        val level = levelOverride ?: observeSelectedLevel().first()
        val dailyWords = resolveWordsForDate(level, date)

        dailyWords.map { w ->
            val isSaved = repo.isWordSaved(w.term)
            DailyWordItem(
                word = w,
                isEnrolled = isSaved
            )
        }
    }

    /**
     * Automatically adds today's 5 words into the user's vocabulary if auto-add is enabled
     * and today has not yet been processed.
     */
    suspend fun ensureDailyWordsAutoAdded(today: LocalDate = LocalDate.now()): List<Long> = withContext(Dispatchers.IO) {
        val autoAddEnabled = settings.dailyWordsAutoAdd.first()
        if (!autoAddEnabled) return@withContext emptyList()

        val lastDateStr = settings.lastDailyWordsDate.first()
        if (lastDateStr == today.toString()) {
            return@withContext emptyList()
        }

        val level = observeSelectedLevel().first()
        val dailyWords = resolveWordsForDate(level, today)

        val addedIds = mutableListOf<Long>()
        for (w in dailyWords) {
            val isAlreadySaved = repo.isWordSaved(w.term)
            if (!isAlreadySaved) {
                val id = repo.addLeveledWord(w, level)
                if (id > 0) {
                    addedIds.add(id)
                }
            }
        }

        settings.setLastDailyWordsDate(today.toString())
        addedIds
    }

    /**
     * Observe whether today's 5 words have already been reviewed by the user.
     */
    fun observeIsTodayReviewed(today: LocalDate = LocalDate.now()): Flow<Boolean> {
        return settings.lastDailyWordsReviewedDate.map { it == today.toString() }
    }

    /**
     * Marks today's 5 words as reviewed, hiding the banner on the main word list screen.
     */
    suspend fun markTodayReviewed(today: LocalDate = LocalDate.now()) {
        settings.setLastDailyWordsReviewedDate(today.toString())
    }

    /**
     * Set today's reviewed state explicitly.
     */
    suspend fun setTodayReviewed(reviewed: Boolean, today: LocalDate = LocalDate.now()) {
        settings.setLastDailyWordsReviewedDate(if (reviewed) today.toString() else "")
    }

    /**
     * Toggles a word's enrollment status in the user's vocabulary.
     * If user explicitly opts out, the word is removed from the list.
     */
    suspend fun setWordEnrolled(word: LeveledWord, enrolled: Boolean, level: VocabularyLevel): Boolean = withContext(Dispatchers.IO) {
        if (enrolled) {
            val id = repo.addLeveledWord(word, level)
            id > 0
        } else {
            repo.removeWordByTerm(word.term)
        }
    }

    /**
     * Enrolls all 5 words for the given list.
     */
    suspend fun enrollAll(words: List<LeveledWord>, level: VocabularyLevel): List<Long> = withContext(Dispatchers.IO) {
        val added = mutableListOf<Long>()
        for (w in words) {
            val id = repo.addLeveledWord(w, level)
            if (id > 0) added.add(id)
        }
        added
    }

    companion object {
        private const val MAX_SHOWN_HISTORY = 1000
    }
}
