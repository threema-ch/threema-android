package ch.threema.app.emojis

import ch.threema.app.preference.service.PreferenceService
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class RecentEmojiStoreTest {
    @Test
    fun `recent emojis can be added, removed and queried`() = runTest {
        val recentEmojis = mutableListOf("🚗", "🐸", "😎")
        val recentEmojiStore = RecentEmojiStore(
            preferenceService = mockk<PreferenceService> {
                every { getRecentEmojis() } answers { recentEmojis }
                every { setRecentEmojis(any()) } answers {
                    recentEmojis.clear()
                    recentEmojis.addAll(firstArg())
                }
            },
        )

        // Initial value is loaded
        assertEquals(listOf("🚗", "🐸", "😎"), recentEmojiStore.get())

        // A new emoji is added to the front
        recentEmojiStore.add("🍕")
        assertEquals(listOf("🍕", "🚗", "🐸", "😎"), recentEmojiStore.get())
        assertEquals(listOf("🍕", "🚗", "🐸", "😎"), recentEmojis)

        // An existing emoji is removed
        recentEmojiStore.remove("🐸")
        assertEquals(listOf("🍕", "🚗", "😎"), recentEmojiStore.get())
        assertEquals(listOf("🍕", "🚗", "😎"), recentEmojis)

        // A non-existing emoji is removed, nothing happens
        recentEmojiStore.remove("🦊")
        assertEquals(listOf("🍕", "🚗", "😎"), recentEmojiStore.get())
        assertEquals(listOf("🍕", "🚗", "😎"), recentEmojis)

        // An already-existing emoji is added, it gets moved to the front
        recentEmojiStore.add("🚗")
        assertEquals(listOf("🚗", "🍕", "😎"), recentEmojiStore.get())
        assertEquals(listOf("🚗", "🍕", "😎"), recentEmojis)

        // When session ends, stored emoji are not affected
        recentEmojiStore.onSessionEnded()
        assertEquals(listOf("🚗", "🍕", "😎"), recentEmojis)

        // Emoji are loaded again the next time they are queried
        recentEmojis.clear()
        recentEmojis.add("🎁")
        assertEquals(listOf("🎁"), recentEmojiStore.get())

        // Lots of emoji are added, only the latest 100 are kept
        repeat(105) {
            recentEmojiStore.add("pretend this is an emoji $it")
        }
        assertEquals(100, recentEmojiStore.get().size)
        assertEquals(100, recentEmojis.size)
    }
}
