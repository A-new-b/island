package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class RequestScopeTest {
    private val photo = Demo.items.first().copy(demo = false)
    private val code = Demo.items[1].copy(demo = false)

    @Test fun explicitNegativeWinsEvenWithPositiveHistory() {
        val p = Profile(signals = listOf(Signal("编程","收藏",4,"old"), Signal("摄影","对话",1)))
        for (auto in listOf(false, true)) {
            assertEquals(listOf(photo), p.rank(listOf(code, photo), auto, "想看摄影，不看编程"))
        }
    }

    @Test fun allExcludedStaysEmptyEvenIfARecommendationWasReturned() {
        assertTrue(Profile().rank(listOf(code), true, "编程先不看").isEmpty())
    }

    @Test fun noUnnecessaryBanOnLiveTopicsOutsideOfDemo() {
        val ceramic = code.copy(title = "一个陶艺家的拉坯过程", topic = "陶瓷", reason = "避开器材导购，关注手法。")
        assertEquals(listOf(ceramic), Profile().rank(listOf(ceramic), true, "想看陶瓷，不看导购"))
    }

    @Test fun dateArchiveCannotCountAsAnOriginalArticle() {
        assertNull(Sources.identity("https://someblog.example/2025/12/"))
        assertNotNull(Sources.identity("https://someblog.example/2025/12/long-article"))
    }
}
