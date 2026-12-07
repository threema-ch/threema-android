package ch.threema.app.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import ch.threema.data.datatypes.ConversationId

/**
 * Scopes [content] to [conversationId]: everything inside resolves its view models from a store that holds this conversation only.
 *
 * Showing another conversation therefore produces a fresh [ConversationViewModel] instead of reconfiguring the existing one.
 *
 * The [ViewModel] from the conversation left behind is cleared right away rather than lingering until the screen closes, which frees all resources.
 */
@Composable
fun WithConversationViewModelStore(
    conversationId: ConversationId,
    content: @Composable () -> Unit,
) {
    val storeOwner = viewModel<SingleConversationViewModelStoreOwner>()
    // Deliberately called during composition rather than from an effect: the store has to be emptied *before* [content] resolves its view
    // model, otherwise the previous conversation's instance would be handed out for the new one. Doing nothing unless the conversation
    // actually changed makes it safe to run on every recomposition.
    storeOwner.switchTo(conversationId)
    CompositionLocalProvider(LocalViewModelStoreOwner provides storeOwner) {
        content()
    }
}

/**
 * A [ViewModelStore] that holds *one* [ViewModel] for a single conversation.
 *
 * Note that [ViewModelStore.put] is not `open` and therefore this owner can not prevent a caller to store a second [ViewModel]. The "single"
 * mechanism relies on the use of [switchTo].
 *
 * Extending [ViewModel] is purely the retention mechanism and not a role.
 */
internal class SingleConversationViewModelStoreOwner : ViewModel(), ViewModelStoreOwner {

    override val viewModelStore = ViewModelStore()

    private var conversationId: ConversationId? = null

    /**
     * Clears the store when the [conversationId] did effectively change.
     *
     * Requesting a [ViewModel] after this switch will therefore result in a new [ViewModel] instance with the old one cleared.
     */
    fun switchTo(conversationId: ConversationId) {
        if (this.conversationId == conversationId) {
            return
        }
        viewModelStore.clear()
        this.conversationId = conversationId
    }

    override fun onCleared() {
        viewModelStore.clear()
    }
}
