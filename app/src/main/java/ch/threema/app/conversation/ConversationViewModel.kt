package ch.threema.app.conversation

import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import ch.threema.app.conversation.messages.ConversationMessageItem
import ch.threema.app.eventbus.GlobalEventBuses
import ch.threema.app.eventbus.events.ActionEvent
import ch.threema.app.eventbus.events.MessageEvent
import ch.threema.app.framework.BaseViewModel
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.routines.MarkAsReadRoutine
import ch.threema.app.services.notification.NotificationService
import ch.threema.app.usecases.avatar.GetAndPrepareAvatarUseCase
import ch.threema.app.usecases.conversation.GetConversationCategoryUseCase
import ch.threema.app.usecases.conversation.MarkConversationAsReadUseCase
import ch.threema.app.usecases.conversation.ReportConversationShortcutUsedUseCase
import ch.threema.common.DispatcherProvider
import ch.threema.data.datatypes.ContactConversationId
import ch.threema.data.datatypes.ConversationCategory
import ch.threema.data.datatypes.ConversationId
import ch.threema.data.datatypes.DistributionListConversationId
import ch.threema.data.datatypes.GroupConversationId
import ch.threema.storage.models.belongsTo
import ch.threema.storage.models.isIncoming
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.core.annotation.InjectedParam

class ConversationViewModel(
    private val getConversationCategoryUseCase: GetConversationCategoryUseCase,
    private val globalEventBuses: GlobalEventBuses,
    private val preferenceService: PreferenceService,
    private val notificationService: NotificationService,
    private val getAndPrepareAvatarUseCase: GetAndPrepareAvatarUseCase,
    private val getConversationUnreadStateUseCase: GetConversationUnreadStateUseCase,
    private val markConversationAsReadUseCase: MarkConversationAsReadUseCase,
    private val watchConversationContactReceiverStateUseCase: WatchConversationContactReceiverStateUseCase,
    private val watchConversationGroupReceiverStateUseCase: WatchConversationGroupReceiverStateUseCase,
    private val watchConversationDistributionListReceiverStateUseCase: WatchConversationDistributionListReceiverStateUseCase,
    private val reportConversationShortcutUsedUseCase: ReportConversationShortcutUsedUseCase,
    private val markAsReadRoutine: MarkAsReadRoutine,
    private val dispatcherProvider: DispatcherProvider,
    conversationMessagePageProducerFactory: ConversationMessagePageProducerFactory,
    @InjectedParam private val conversationId: ConversationId,
    @InjectedParam private val hasInitialFocus: Boolean,
    @InjectedParam private val initialText: String,
) : BaseViewModel<ConversationScreenState, ConversationScreenEvent>() {

    /**
     * Where the unread separator belongs in the conversation currently shown.
     *
     * Captured in [captureConversationUnreadState] when this ViewModel becomes active.
     *
     * As long as this is `null`, the [ConversationMessagePageProducer] will never emit message items.
     */
    private val _conversationUnreadState: MutableStateFlow<ConversationUnreadState?> = MutableStateFlow(null)
    val conversationUnreadState: StateFlow<ConversationUnreadState?> = _conversationUnreadState.asStateFlow()

    /**
     * Deliberately *not* derived from the view model being active: activity outlives the screen by a few seconds on purpose, to bridge
     * configuration changes.
     */
    private val isScreenResumed: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /**
     * Deliberately *not* part of the immutable [ConversationScreenState].
     *
     * This has to be a dedicated flow, so the UI can use [androidx.paging.compose.collectAsLazyPagingItems].
     */
    val messages: Flow<PagingData<ConversationMessageItem>> =
        conversationMessagePageProducerFactory
            .create(conversationId)
            .call(
                conversationUnreadState = conversationUnreadState,
                onStructuralChange = ::onStructuralPagingSourceChange,
                coroutineScope = viewModelScope,
            )

    override suspend fun initialize(): ConversationScreenState {
        runWhenActive {
            produceOngoingState()
        }
        runWhenActive {
            if (currentViewState.secureConversationState.showConversationContent) {
                emitGlobalEventConversationOpened()
            }
            markFollowingIncomingMessagesAsRead()
        }
        runWhenActive {
            notificationService.setVisibleConversation(conversationId)
        }
        runWhenActive {
            reportConversationShortcutUsedUseCase.call(conversationId)
        }

        val initialState = produceInitialState()

        when (val secureConversationState = initialState.secureConversationState) {
            is SecureConversationState.Public -> {
                captureConversationUnreadState()
            }
            is SecureConversationState.Private -> {
                if (secureConversationState.appLockConfigured) {
                    emitEvent(ConversationScreenEvent.CheckAppLock)
                }
            }
        }

        return initialState
    }

    private suspend fun captureConversationUnreadState() {
        _conversationUnreadState.value = getConversationUnreadStateUseCase.call(conversationId)
    }

    private fun onStructuralPagingSourceChange() {
        // Removes the unread separator. Deliberately `Read` and not `null`: `null` means "not captured yet" and is what the first page
        // load waits on, so it must never be used to express "there is no separator anymore".
        _conversationUnreadState.value = ConversationUnreadState.Read
    }

    private suspend fun produceInitialState(): ConversationScreenState {
        val receiverState = getInitialReceiverState()
        val secureConversationState =
            if (receiverState is ConversationReceiverState.Unknown) {
                SecureConversationState.Public
            } else {
                getSecureConversationState()
            }
        return ConversationScreenState(
            conversationId = conversationId,
            hasInitialFocus = hasInitialFocus,
            text = initialText,
            receiverState = receiverState,
            secureConversationState = secureConversationState,
        )
    }

    private suspend fun getInitialReceiverState(): ConversationReceiverState =
        when (val id = conversationId) {
            is ContactConversationId ->
                watchConversationContactReceiverStateUseCase.call(contactConversationId = id).first()
            is GroupConversationId ->
                watchConversationGroupReceiverStateUseCase.call(groupConversationId = id).first()
            is DistributionListConversationId ->
                watchConversationDistributionListReceiverStateUseCase.call(distributionListConversationId = id).first()
        }

    private suspend fun produceOngoingState() {
        watchReceiverState().collect { conversationReceiverState ->
            updateViewState {
                copy(
                    receiverState = conversationReceiverState,
                )
            }
        }
    }

    private fun watchReceiverState(): Flow<ConversationReceiverState> =
        when (val id = conversationId) {
            is ContactConversationId ->
                watchConversationContactReceiverStateUseCase.call(contactConversationId = id)
            is GroupConversationId ->
                watchConversationGroupReceiverStateUseCase.call(groupConversationId = id)
            is DistributionListConversationId ->
                watchConversationDistributionListReceiverStateUseCase.call(distributionListConversationId = id)
        }

    /**
     * Every incoming message while this conversation is shown must be marked as read.
     *
     * Messages are not marked as read while the screen is paused, or while the user did not unlock a locked conversation. What arrived
     * during a pause is caught up on in [onScreenResume].
     *
     * @see MarkAsReadRoutine
     */
    private suspend fun markFollowingIncomingMessagesAsRead() {
        globalEventBuses.messages.collect { event ->
            if (
                isScreenResumed.value &&
                event is MessageEvent.NewMessage &&
                event.message.belongsTo(conversationId) &&
                event.message.isIncoming &&
                currentViewState.secureConversationState.showConversationContent
            ) {
                markAsReadRoutine.run(
                    message = event.message,
                    conversationId = conversationId,
                )
            }
        }
    }

    private suspend fun getSecureConversationState(): SecureConversationState =
        withContext(dispatcherProvider.io) {
            when (getConversationCategoryUseCase.call(conversationId)) {
                ConversationCategory.DEFAULT -> SecureConversationState.Public
                ConversationCategory.PROTECTED -> SecureConversationState.Private.locked(
                    appLockConfigured = preferenceService.hasLockMechanism(),
                )
            }
        }

    private fun emitGlobalEventConversationOpened() {
        globalEventBuses.actions.emit(
            event = ActionEvent.ConversationOpened(conversationId),
        )
    }

    suspend fun provideAvatarBitmap(conversationId: ConversationId) =
        getAndPrepareAvatarUseCase.call(conversationId)

    fun onScreenResume() {
        isScreenResumed.value = true
        notificationService.setVisibleConversation(conversationId)
        runAction {
            if (currentViewState.secureConversationState.showConversationContent) {
                markConversationAsReadUseCase.call(conversationId)
            }
        }
    }

    fun onScreenPause() {
        isScreenResumed.value = false
        notificationService.setVisibleConversation(null)
    }

    fun onAppLockUnlocked() = runAction {
        val currentSecureConversationState = currentViewState.secureConversationState
        if (currentSecureConversationState is SecureConversationState.Private) {
            emitGlobalEventConversationOpened()
            captureConversationUnreadState()
            updateViewState {
                copy(secureConversationState = SecureConversationState.Private.unlocked())
            }
            markConversationAsReadUseCase.call(conversationId)
        }
    }

    fun onTextChange(text: String) = runAction {
        updateViewState {
            copy(
                text = text,
            )
        }
    }
}
