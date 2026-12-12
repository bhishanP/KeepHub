package com.keephub.core.data.daily

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class DailyWordBankTest {

    @Test
    fun allLevels_haveSufficientCuratedWords() {
        for (level in VocabularyLevel.entries) {
            val words = DailyWordBank.words[level]
            assertNotNull("Words for level $level should exist", words)
            assertTrue("Level $level should have at least 25 words", (words?.size ?: 0) >= 25)
            // Verify every word has complete metadata
            words?.forEach { w ->
                assertTrue("Term should not be blank", w.term.isNotBlank())
                assertTrue("POS should not be blank", w.pos.isNotBlank())
                assertTrue("Definition should not be blank", w.definition.isNotBlank())
                assertTrue("Example should not be blank", w.example.isNotBlank())
                assertTrue("Mnemonic should not be blank", w.mnemonic.isNotBlank())
                assertEquals(level, w.level)
            }
        }
    }

    @Test
    fun getWordsForDate_returnsExactlyFiveWords() {
        val today = LocalDate.of(2026, 11, 10)
        for (level in VocabularyLevel.entries) {
            val dailyWords = DailyWordBank.getWordsForDate(level, today)
            assertEquals(5, dailyWords.size)
            // All 5 words should be distinct
            assertEquals(5, dailyWords.map { it.term }.distinct().size)
        }
    }

    @Test
    fun getWordsForDate_consecutiveDays_rotateWords() {
        val day1 = LocalDate.of(2026, 11, 10)
        val day2 = LocalDate.of(2026, 11, 11)

        val wordsDay1 = DailyWordBank.getWordsForDate(VocabularyLevel.INTERMEDIATE, day1).map { it.term }
        val wordsDay2 = DailyWordBank.getWordsForDate(VocabularyLevel.INTERMEDIATE, day2).map { it.term }

        // Starting sets should differ between consecutive days
        assertNotEquals(wordsDay1, wordsDay2)
    }

    @Test
    fun getWordsForDate_isDeterministicAndStable() {
        val date = LocalDate.of(2026, 11, 10)
        val firstFetch = DailyWordBank.getWordsForDate(VocabularyLevel.BEGINNER, date)
        val secondFetch = DailyWordBank.getWordsForDate(VocabularyLevel.BEGINNER, date)
        assertEquals(5, firstFetch.size)
        assertEquals(firstFetch.map { it.term }, secondFetch.map { it.term })
    }

    @Test
    fun vocabularyLevel_fromCode_defaultsSafely() {
        assertEquals(VocabularyLevel.BEGINNER, VocabularyLevel.fromCode("BEGINNER"))
        assertEquals(VocabularyLevel.BEGINNER, VocabularyLevel.fromCode("beginner"))
        assertEquals(VocabularyLevel.ADVANCED, VocabularyLevel.fromCode("ADVANCED"))
        assertEquals(VocabularyLevel.INTERMEDIATE, VocabularyLevel.fromCode("unknown"))
        assertEquals(VocabularyLevel.INTERMEDIATE, VocabularyLevel.fromCode(null))
    }

    @Test
    fun selectWordsForDate_excludesPreviouslyShownEvenWhenNotSaved() {
        val date = LocalDate.of(2026, 11, 10)
        val firstBatch = DailyWordBank.selectWordsForDate(VocabularyLevel.INTERMEDIATE, date)
        assertFalse(firstBatch.poolExhausted)

        // User declines all 5 words (savedTerms is empty, but shownTerms keeps all 5)
        val excluded = firstBatch.words.map { it.term }.toSet()
        val nextBatch = DailyWordBank.selectWordsForDate(
            level = VocabularyLevel.INTERMEDIATE,
            date = date.plusDays(1),
            excludedTerms = excluded,
            savedTerms = emptySet()
        )

        assertEquals(5, nextBatch.words.size)
        assertFalse(nextBatch.poolExhausted)
        assertTrue(nextBatch.words.none { it.term.lowercase() in excluded })
    }

    @Test
    fun selectWordsForDate_sevenConsecutiveDays_neverRepeatsPreviouslyShownWords() {
        val startDate = LocalDate.of(2026, 11, 10)
        val shownHistory = mutableSetOf<String>()

        for (day in 0L until 7L) {
            val res = DailyWordBank.selectWordsForDate(
                level = VocabularyLevel.BEGINNER,
                date = startDate.plusDays(day),
                excludedTerms = shownHistory,
                savedTerms = emptySet()
            )
            assertEquals(5, res.words.size)
            assertFalse("Day $day should not exhaust 35-word pool", res.poolExhausted)
            for (w in res.words) {
                assertTrue("Word ${w.term} repeated on day $day", shownHistory.add(w.term.lowercase()))
            }
        }
        assertEquals(35, shownHistory.size)
    }

    @Test
    fun selectWordsForDate_whenPoolExhausted_performsControlledRefreshPrefersUnsavedAndOldest() {
        val pool = DailyWordBank.words[VocabularyLevel.ADVANCED]!!
        val allTerms = pool.map { it.term.lowercase() }
        // Keep 2 words unseen, mark the rest as shown, and mark first 15 as saved in vocabulary
        val unseen = allTerms.takeLast(2).toSet()
        val shown = allTerms.dropLast(2)
        val saved = shown.drop(5).toSet() // first 5 shown are NOT saved, rest are saved

        val res = DailyWordBank.selectWordsForDate(
            level = VocabularyLevel.ADVANCED,
            date = LocalDate.of(2026, 12, 12),
            excludedTerms = shown.toSet(),
            savedTerms = saved,
            shownOrder = shown
        )

        assertTrue(res.poolExhausted)
        assertEquals(5, res.words.size)
        val resultTerms = res.words.map { it.term.lowercase() }.toSet()
        assertEquals(5, resultTerms.size)
        // Must include the 2 unseen words first
        assertTrue(resultTerms.containsAll(unseen))
        // Remaining 3 slots should come from unsaved/oldest shown words rather than saved ones
        val refreshed = resultTerms - unseen
        assertTrue(refreshed.none { it in saved })
    }
}
