package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class KnowledgePolicyTest {
    private val works = Demo.items.take(6)
    private val fresh = IslandState(real = true, provider = AiProvider.DEEPSEEK)
    private fun opened(n: Int) = works.take(n).fold(fresh) { s, w -> s.recordVisit(w, 1000L) }
    private fun enable(s: IslandState) = s.withShelf(s.shelf.copy(autoProvider = s.aiIdentity))

    @Test fun changingOneCredentialCancelsOnlyItsOwnAutomaticBatches() {
        val manual = enable(opened(5))
        val both = enable(manual.copy(auto = true, provider = AiProvider.HUOYU))
        val next = both.revokeKnowledge(AiProvider.DEEPSEEK)
        assertEquals(both.shelf, next.shelf)
        assertEquals("", next.copy(auto = false).shelf.autoProvider)
        assertEquals(5, next.copy(auto = false).shelf.history.size)
    }

    @Test fun fiveDistinctWorksRequireExplicitPermissionForThisProfileAndModel() {
        assertTrue(KnowledgePolicy.automatic(opened(6)).isEmpty())
        assertTrue(KnowledgePolicy.automatic(enable(opened(4).toggleBookmark(works[0]))).isEmpty())
        val granted = enable(opened(6))
        assertEquals(works.take(5), KnowledgePolicy.automatic(granted))
        assertTrue(KnowledgePolicy.automatic(granted.copy(auto = true)).isEmpty())
        assertTrue(KnowledgePolicy.automatic(granted.copy(provider = AiProvider.HUOYU)).isEmpty())
        assertTrue(KnowledgePolicy.automatic(granted.copy(models = mapOf("DEEPSEEK" to "other-model"))).isEmpty())
    }

    @Test fun failedBatchIsParkedAcrossRestartAndNewVisits() {
        val s = enable(opened(5))
        val mark = KnowledgePolicy.fingerprint(s, works.take(5))
        val next = s.withShelf(s.shelf.copy(attempted = mark)).recordVisit(works[5], 2000)
        val restored = LocalFormat.decode(LocalFormat.encode(next))
        assertTrue(KnowledgePolicy.automatic(restored).isEmpty())
        assertFalse(mark.contains(works.first().id))
    }

    @Test fun completedIndexOutlivesHistoryButManualRemovalPreventsAutomaticRebirth() {
        val s = opened(2).toggleBookmark(works.first())
        val rows = KnowledgeEngine.sample(works.take(2))
        val indexed = KnowledgePolicy.add(s, rows, rows.map { it.work.id }.toSet())
        val later = LocalFormat.decode(LocalFormat.encode(indexed)).pruneHistory(31L * 86_400_000)
        assertEquals(2, later.shelf.entries.size)
        assertTrue(later.shelf.history.isEmpty())
        val removed = KnowledgePolicy.forget(later, setOf(works.first().id))
        assertEquals(1, removed.bookmarks.size)
        assertTrue(KnowledgePolicy.pending(removed).isEmpty())
        assertEquals(1, removed.shelf.entries.size)
        assertEquals(1, KnowledgePolicy.pending(removed.copy(auto = true)).size)
        assertTrue(removed.copy(auto = true).shelf.entries.isEmpty())
    }

    @Test fun lateAnswerCannotBringBackDeletedMaterialOrInjectANewLink() {
        val s = opened(2).removeVisit(works.first().id)
        val wrong = KnowledgeEngine.sample(works)
        val next = KnowledgePolicy.add(s, wrong, setOf(works[0].id, works[1].id))
        assertEquals(listOf(works[1].id), next.shelf.entries.map { it.work.id })
    }

    @Test fun providersAreDistinctAndNoKeysInPublicPreferences() {
        assertEquals(4, AiProvider.entries.map { it.host }.toSet().size)
        AiProvider.entries.forEach { p ->
            assertTrue(p.validModel(p.defaultModel))
            assertFalse(p.validModel("https://example.org"))
            assertFalse(p.validModel("sk-" + "k".repeat(19)))
            assertFalse(AiSession(p, p.defaultModel, "hidden-fixture").toString().contains("hidden-fixture"))
        }
        assertFalse(AiProvider.BAILIAN.validModel("other"))
        assertEquals(AiProvider.BAILIAN, LocalFormat.decode(listOf(Snapshot("shared","{}"))).provider)
    }

    @Test fun companionOnlySendsRelevantVisibleCardFields() {
        val card = works.first().copy(demo = false)
        val s = fresh.update(Profile(feed = listOf(card)))
        assertTrue(PartnerAI.context(s, card, "聊聊天").isEmpty())
        assertTrue(PartnerAI.context(s.copy(tab = 1), card, "这条怎么样").isEmpty())
        val text = PartnerAI.context(s, card, "为什么推荐这条")
        assertEquals(java.text.Normalizer.normalize(card.title, java.text.Normalizer.Form.NFKC), text.substringBefore(" · "))
        assertFalse(text.contains(card.url))
    }
}
