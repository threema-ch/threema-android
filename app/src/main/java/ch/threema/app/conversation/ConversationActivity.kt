package ch.threema.app.conversation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.fragment.compose.AndroidFragment
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import ch.threema.android.buildActivityIntent
import ch.threema.android.buildBundle
import ch.threema.android.getParcelableExtraCompat
import ch.threema.app.AppConstants
import ch.threema.app.R
import ch.threema.app.activities.DistributionListAddActivity
import ch.threema.app.activities.GroupDetailActivity
import ch.threema.app.activities.ThreemaActivity
import ch.threema.app.applock.CheckAppLockContract
import ch.threema.app.compose.common.BlockScreenCapture
import ch.threema.app.compose.common.VerificationLevelDisplay
import ch.threema.app.compose.common.appbars.AppBar
import ch.threema.app.compose.common.appbars.NavigationIcon
import ch.threema.app.compose.common.avatar.AvatarAsync
import ch.threema.app.compose.common.extensions.get
import ch.threema.app.compose.common.extensions.pxToDp
import ch.threema.app.compose.common.immutables.ImmutableBitmap
import ch.threema.app.compose.common.spacer.SpacerHorizontal
import ch.threema.app.compose.common.spacer.SpacerVertical
import ch.threema.app.compose.common.text.ThemedText
import ch.threema.app.compose.common.text.conversation.ConversationText
import ch.threema.app.compose.preview.PreviewData
import ch.threema.app.compose.theme.ThreemaTheme
import ch.threema.app.compose.theme.ThreemaThemePreview
import ch.threema.app.compose.theme.dimens.GridUnit
import ch.threema.app.compose.theme.dimens.isTabletLayout
import ch.threema.app.compose.theme.dimens.responsive
import ch.threema.app.contactdetails.ContactDetailActivity
import ch.threema.app.conversation.messages.ConversationMessageItem
import ch.threema.app.conversation.messages.ConversationMessageList
import ch.threema.app.conversation.wallpaper.ConversationWallpaper
import ch.threema.app.conversations.ConversationsFragment
import ch.threema.app.fragments.composemessage.ComposeMessageFragment
import ch.threema.app.framework.EventHandler
import ch.threema.app.framework.WithViewState
import ch.threema.app.usecases.conversations.AvatarIteration
import ch.threema.app.usecases.groups.GroupDisplayName
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.AvailabilityStatus
import ch.threema.data.datatypes.ContactConversationId
import ch.threema.data.datatypes.ConversationId
import ch.threema.data.datatypes.DistributionListConversationId
import ch.threema.data.datatypes.GroupConversationId
import ch.threema.domain.models.VerificationLevel
import ch.threema.domain.models.WorkVerificationLevel
import ch.threema.storage.models.MessageModel
import ch.threema.storage.models.requireConversationId
import kotlinx.coroutines.flow.Flow
import kotlinx.parcelize.Parcelize
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

private val logger = getThreemaLogger("ConversationActivity")

@Parcelize
@Immutable
data class ConversationArguments(
    val conversationId: ConversationId,
    val hasInitialFocus: Boolean,
    val initialText: String,
) : Parcelable

class ConversationActivity : ThreemaActivity() {

    /**
     * The conversation to show, as Compose state so that a new intent re-keys the screen instead of reconfiguring it.
     */
    private var arguments: ConversationArguments? by mutableStateOf(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) {
            return
        }

        val conversationArguments = intent.getConversationArguments()
        if (conversationArguments == null) {
            finish()
            return
        }
        arguments = conversationArguments
        setContent()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val conversationArguments = intent.getConversationArguments()
            ?: return
        setIntent(intent)
        this.arguments = conversationArguments
    }

    private fun setContent() {
        setContent {
            val arguments = this.arguments ?: return@setContent
            ThreemaTheme {
                WithConversationViewModelStore(
                    conversationId = arguments.conversationId,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        ConversationScreen(
                            arguments = arguments,
                            onClickBack = ::finish,
                            onClickHeaderContent = ::onClickConversationHeader,
                        )
                    }
                }
            }
        }
    }

    private fun onClickConversationHeader(conversationId: ConversationId) {
        val intent = when (conversationId) {
            is ContactConversationId -> {
                logger.info("Clicked title of contact chat")
                ContactDetailActivity.createIntent(
                    /* context = */
                    this,
                    /* identity = */
                    conversationId.identity,
                    /* readOnly = */
                    true,
                )
            }
            is GroupConversationId -> {
                logger.info("Clicked title of group chat")
                GroupDetailActivity.createIntent(
                    /* context = */
                    this,
                    /* groupDatabaseId = */
                    conversationId.groupDatabaseId,
                )
            }
            is DistributionListConversationId -> {
                logger.info("Clicked title of distribution list")
                DistributionListAddActivity.createIntent(
                    context = this,
                    distributionListId = conversationId.distributionListId,
                )
            }
        }
        startActivity(intent)
    }

    companion object {

        private const val INTENT_DATA_CONVERSATION_ARGUMENTS = "conversation-arguments"

        @JvmStatic
        fun createIntent(
            context: Context,
            arguments: ConversationArguments,
        ) = buildActivityIntent<ConversationActivity>(context) {
            putExtra(INTENT_DATA_CONVERSATION_ARGUMENTS, arguments)
        }

        @JvmStatic
        @JvmOverloads
        fun createIntentJumpToMessage(
            context: Context,
            message: MessageModel,
            overrideBackToHomeBehavior: Boolean? = null,
        ) = buildActivityIntent<ConversationActivity>(context) {
            val conversationArguments = ConversationArguments(
                conversationId = message.requireConversationId(),
                hasInitialFocus = false,
                initialText = "",
            )
            putExtra(INTENT_DATA_CONVERSATION_ARGUMENTS, conversationArguments)
            putExtra(ComposeMessageFragment.EXTRA_API_MESSAGE_ID, message.apiMessageId)
            putExtra(ComposeMessageFragment.EXTRA_SEARCH_QUERY, " ")
            if (overrideBackToHomeBehavior != null) {
                putExtra(ComposeMessageFragment.EXTRA_OVERRIDE_BACK_TO_HOME_BEHAVIOR, overrideBackToHomeBehavior)
            }
        }

        private fun Intent.getConversationArguments(): ConversationArguments? =
            getParcelableExtraCompat<ConversationArguments?>(INTENT_DATA_CONVERSATION_ARGUMENTS)
                .also { arguments ->
                    if (arguments == null) {
                        logger.error("Missing required conversation arguments")
                    }
                }
    }
}

@Composable
private fun ConversationScreen(
    arguments: ConversationArguments,
    onClickBack: () -> Unit,
    onClickHeaderContent: (ConversationId) -> Unit,
) {
    val viewModel: ConversationViewModel = koinViewModel {
        parametersOf(arguments.conversationId, arguments.hasInitialFocus, arguments.initialText)
    }

    val checkAppLockLauncher = rememberLauncherForActivityResult(CheckAppLockContract()) { unlocked ->
        if (unlocked) {
            viewModel.onAppLockUnlocked()
        } else {
            onClickBack()
        }
    }
    EventHandler(viewModel) { event ->
        when (event) {
            is ConversationScreenEvent.CheckAppLock -> checkAppLockLauncher.launch()
        }
    }

    LifecycleResumeEffect(viewModel) {
        viewModel.onScreenResume()
        onPauseOrDispose {
            viewModel.onScreenPause()
        }
    }

    WithViewState(viewModel) { state ->
        // Keeps its previous value while the next conversation initializes, so that switching between two conversations does not toggle
        // FLAG_SECURE off and on again. Nothing of the next conversation is on screen yet at that point.
        var blockScreenCapture by remember { mutableStateOf(false) }
        if (state != null) {
            blockScreenCapture = state.secureConversationState is SecureConversationState.Private
        }
        BlockScreenCapture(enabled = blockScreenCapture)

        if (state?.secureConversationState?.showMissingAppLockContent == true) {
            MissingAppLockContent(
                onDismissRequest = onClickBack,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxSize(),
            ) {
                if (isTabletLayout()) {
                    AndroidFragment<ConversationsFragment>(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(dimensionResource(R.dimen.message_fragment_width))
                            .clip(
                                shape = RoundedCornerShape(
                                    topEnd = GridUnit.x4,
                                    bottomEnd = GridUnit.x4,
                                ),
                            ),
                        arguments = buildBundle {
                            putParcelable(AppConstants.INTENT_DATA_CONVERSATION_ID, arguments.conversationId)
                        },
                    )
                }

                if (isTabletLayout()) {
                    SpacerHorizontal(GridUnit.x2_5)
                }

                val conversationUnreadState by viewModel.conversationUnreadState.collectAsStateWithLifecycle()

                ConversationScreenContent(
                    modifier =
                    if (isTabletLayout()) {
                        Modifier
                            .clip(
                                shape = RoundedCornerShape(
                                    topStart = GridUnit.x4,
                                    bottomStart = GridUnit.x4,
                                ),
                            )
                    } else {
                        Modifier
                    },
                    conversationId = arguments.conversationId,
                    onClickBack = onClickBack,
                    avatarBitmapProvider = viewModel::provideAvatarBitmap,
                    state = state,
                    messagesFlow = viewModel.messages,
                    conversationUnreadState = conversationUnreadState,
                    onClickHeaderContent = {
                        onClickHeaderContent(arguments.conversationId)
                    },
                    onTextChange = viewModel::onTextChange,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationScreenContent(
    modifier: Modifier,
    conversationId: ConversationId,
    onClickBack: () -> Unit,
    state: ConversationScreenState?,
    messagesFlow: Flow<PagingData<ConversationMessageItem>>,
    conversationUnreadState: ConversationUnreadState?,
    avatarBitmapProvider: suspend (ConversationId) -> ImmutableBitmap?,
    onClickHeaderContent: () -> Unit,
    onTextChange: (String) -> Unit,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            AppBar(
                navigationIcon = NavigationIcon.back(
                    onClick = onClickBack,
                ),
                content = {
                    if (state == null) {
                        return@AppBar
                    }
                    Row(
                        modifier = Modifier
                            .clip(
                                shape = RoundedCornerShape(8.dp),
                            )
                            .clickable(
                                onClick = onClickHeaderContent,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.shouldShowAvatar) {
                            AvatarAsync(
                                conversationId = state.conversationId,
                                bitmapProvider = avatarBitmapProvider,
                                contentDescription = stringResource(
                                    id = when (state.receiverState) {
                                        is ConversationReceiverState.Contact -> R.string.prefs_header_chat
                                        is ConversationReceiverState.Group -> R.string.distribution_list
                                        is ConversationReceiverState.DistributionList -> R.string.prefs_group_notifications
                                        is ConversationReceiverState.Unknown -> R.string.unknown
                                    },
                                ),
                                fallbackIcon = when (state.receiverState) {
                                    is ConversationReceiverState.Contact -> R.drawable.ic_contact
                                    is ConversationReceiverState.Group -> R.drawable.ic_group
                                    is ConversationReceiverState.DistributionList -> R.drawable.ic_distribution_list_avatar
                                    is ConversationReceiverState.Unknown -> R.drawable.ic_contact
                                },
                                showIdentityTypeBadge = when (state.receiverState) {
                                    is ConversationReceiverState.Contact -> state.receiverState.showIdentityTypeBadge
                                    is ConversationReceiverState.Group -> false
                                    is ConversationReceiverState.DistributionList -> false
                                    is ConversationReceiverState.Unknown -> false
                                },
                                availabilityStatus = when (state.receiverState) {
                                    is ConversationReceiverState.Contact -> state.receiverState.availabilityStatus
                                    is ConversationReceiverState.DistributionList -> null
                                    is ConversationReceiverState.Group -> null
                                    is ConversationReceiverState.Unknown -> null
                                },
                                avatarIteration = state.receiverState.avatarIteration,
                            )
                            SpacerHorizontal(GridUnit.x1.responsive)
                        }
                        AppBarContent(state.receiverState)
                    }
                },
                actions = {
                    // TODO(ANDR-4609): Show and hide based on user call preference
                    if (
                        state != null &&
                        state.receiverState !is ConversationReceiverState.DistributionList &&
                        !(state.receiverState is ConversationReceiverState.Group && !state.receiverState.userIsMember)
                    ) {
                        IconButton(
                            onClick = {},
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_phone_locked_outline),
                                contentDescription = stringResource(R.string.threema_call),
                            )
                        }
                    }

                    // TODO(ANDR-4604): Implement different mute states
                    if (
                        state != null &&
                        (state.receiverState is ConversationReceiverState.Contact || state.receiverState is ConversationReceiverState.Group)
                    ) {
                        IconButton(
                            onClick = {},
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_notifications_active_outline),
                                contentDescription = stringResource(R.string.notifications_settings),
                            )
                        }
                    }

                    IconButton(
                        onClick = {},
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_more),
                            contentDescription = stringResource(R.string.cd_menu_more),
                        )
                    }
                },
            )
        },
    ) { insetsPadding ->
        ConversationScreenBodyContent(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = insetsPadding.calculateTopPadding(),
                ),
            conversationId = conversationId,
            messagesFlow = messagesFlow,
            conversationUnreadState = conversationUnreadState,
            state = state,
            insetsPadding = insetsPadding,
            onTextChange = onTextChange,
        )
    }
}

@Composable
private fun ConversationScreenBodyContent(
    modifier: Modifier,
    conversationId: ConversationId,
    messagesFlow: Flow<PagingData<ConversationMessageItem>>,
    conversationUnreadState: ConversationUnreadState?,
    state: ConversationScreenState?,
    insetsPadding: PaddingValues,
    onTextChange: (String) -> Unit,
) {
    // Collected unconditionally, so that the page load starts with the very first composition instead of queueing behind the view state
    // and the first layout pass. The pager resolves its anchor through a suspending call of its own and therefore does not depend on
    // anything that has been composed yet. Whether the result is *shown* is still decided by the guard below.
    val messages = messagesFlow.collectAsLazyPagingItems()

    Box(
        modifier = modifier,
    ) {
        ConversationWallpaper(
            modifier = Modifier.fillMaxSize(),
            conversationId = conversationId,
        )
        var messageInputHeightPx by remember { mutableIntStateOf(0) }
        if (
            state != null &&
            state.secureConversationState.showConversationContent &&
            state.receiverState !is ConversationReceiverState.Unknown &&
            messageInputHeightPx > 0
        ) {
            ConversationMessageList(
                modifier = Modifier.fillMaxSize(),
                messages = messages,
                conversationUnreadState = conversationUnreadState,
                contentPadding = PaddingValues(
                    top = GridUnit.x1,
                    end = insetsPadding.calculateEndPadding(LocalLayoutDirection.current),
                    bottom = messageInputHeightPx.pxToDp() + GridUnit.x1,
                    start = insetsPadding.calculateStartPadding(LocalLayoutDirection.current),
                ),
            )
        }
        MessageInput(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .onSizeChanged { size ->
                    messageInputHeightPx = size.height
                },
            insetsPadding = insetsPadding,
            hasInitialFocus = state?.hasInitialFocus ?: false,
            text = state?.text ?: "",
            onTextChange = onTextChange,
        )
    }
}

@Composable
private fun MessageInput(
    modifier: Modifier = Modifier,
    insetsPadding: PaddingValues,
    hasInitialFocus: Boolean,
    text: String,
    onTextChange: (String) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }

    var textFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = text,
                selection = TextRange(text.length),
            ),
        )
    }

    LaunchedEffect(text) {
        if (text != textFieldValue.text) {
            textFieldValue = TextFieldValue(
                text = text,
                selection = TextRange(text.length),
            )
        }
    }

    LaunchedEffect(hasInitialFocus) {
        if (hasInitialFocus) {
            focusRequester.requestFocus()
        }
    }

    val layoutDirection = LocalLayoutDirection.current
    val insetsPaddingStart =
        if (isTabletLayout()) {
            0.dp
        } else {
            insetsPadding.calculateStartPadding(layoutDirection)
        }

    val insetsPaddingEnd = insetsPadding.calculateEndPadding(layoutDirection)

    Row(
        modifier = modifier
            .imePadding()
            .padding(
                start = insetsPaddingStart,
                bottom = insetsPadding.calculateBottomPadding(),
                end = insetsPaddingEnd,
            )
            .padding(
                horizontal = GridUnit.x1,
                vertical = GridUnit.x0_5,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester),
            placeholder = {
                Text(
                    text = stringResource(R.string.compose_message_and_enter),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium,
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Send,
            ),
            value = textFieldValue,
            onValueChange = { value ->
                textFieldValue = value
                onTextChange(value.text)
            },
            colors = OutlinedTextFieldDefaults.colors().copy(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                errorContainerColor = MaterialTheme.colorScheme.surface,
                disabledContainerColor = MaterialTheme.colorScheme.surface,
            ),
            shape = RoundedCornerShape(50),
            prefix = {
                IconButton(
                    modifier = Modifier.size(32.dp),
                    onClick = {},
                ) {
                    Icon(
                        modifier = Modifier.size(24.dp),
                        painter = painterResource(R.drawable.ic_emoji),
                        contentDescription = stringResource(R.string.select_emoji),
                    )
                }
            },
            suffix = {
                Row(
                    modifier = Modifier.wrapContentSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(GridUnit.x1),
                ) {
                    IconButton(
                        modifier = Modifier.size(32.dp),
                        onClick = {},
                    ) {
                        Icon(
                            modifier = Modifier.size(24.dp),
                            painter = painterResource(R.drawable.ic_camera),
                            contentDescription = stringResource(R.string.take_photo),
                        )
                    }
                    IconButton(
                        modifier = Modifier.size(32.dp),
                        onClick = {},
                    ) {
                        Icon(
                            modifier = Modifier.size(24.dp),
                            painter = painterResource(R.drawable.ic_attachment),
                            contentDescription = stringResource(R.string.add_attachment),
                        )
                    }
                }
            },
        )

        SpacerHorizontal(GridUnit.x1)

        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(
                    shape = RoundedCornerShape(50),
                )
                .background(
                    color = MaterialTheme.colorScheme.primary,
                )
                .clickable(
                    onClick = {},
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                modifier = Modifier,
                painter = painterResource(R.drawable.ic_send),
                contentDescription = stringResource(R.string.send),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

@Composable
private fun AppBarContent(receiverState: ConversationReceiverState) {
    Column(
        modifier = Modifier
            .padding(
                all = GridUnit.x0_5,
            ),
    ) {
        when (receiverState) {
            is ConversationReceiverState.Contact -> AppBarContentContactConversation(receiverState)
            is ConversationReceiverState.Group -> AppBarContentGroupConversation(receiverState)
            is ConversationReceiverState.DistributionList -> AppBarContentDistributionListConversation(receiverState)
            is ConversationReceiverState.Unknown -> AppBarContentUnknownConversation()
        }
    }
}

@Composable
private fun AppBarContentContactConversation(
    state: ConversationReceiverState.Contact,
) {
    ConversationText(
        rawInput = state.displayName,
        textStyle = MaterialTheme.typography.titleLarge,
        maxLines = 1,
        markupEnabled = false,
    )
    SpacerVertical(GridUnit.x0_25)
    VerificationLevelDisplay(
        modifier = Modifier.sizeIn(
            maxHeight = 8.dp,
        ),
        verificationLevel = state.verificationLevel,
        workVerificationLevel = state.workVerificationLevel,
    )
    SpacerVertical(GridUnit.x0_5)
}

@Composable
private fun AppBarContentGroupConversation(
    state: ConversationReceiverState.Group,
) {
    ConversationText(
        rawInput = state.displayName.get(),
        textStyle = MaterialTheme.typography.titleLarge.copy(
            textDecoration = if (state.userIsMember) TextDecoration.None else TextDecoration.LineThrough,
        ),
        maxLines = 1,
        markupEnabled = false,
    )
    SpacerVertical(GridUnit.x0_25)
    ConversationText(
        rawInput = state.members,
        textStyle = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        markupEnabled = false,
    )
}

@Composable
private fun AppBarContentDistributionListConversation(
    state: ConversationReceiverState.DistributionList,
) {
    ConversationText(
        rawInput = if (state.isAdHoc) {
            stringResource(R.string.threema_message_to, "")
        } else {
            state.displayName
        },
        textStyle = MaterialTheme.typography.titleLarge,
        maxLines = 1,
        markupEnabled = false,
    )
    SpacerVertical(GridUnit.x0_25)
    ConversationText(
        rawInput = state.members,
        textStyle = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        markupEnabled = false,
    )
}

@Composable
private fun AppBarContentUnknownConversation() {
    ThemedText(
        text = stringResource(R.string.unknown),
        style = MaterialTheme.typography.titleLarge,
        color = LocalContentColor.current,
        maxLines = 1,
    )
}

@Composable
private fun MissingAppLockContent(
    onDismissRequest: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
    ) { insetsPadding ->
        AlertDialog(
            modifier = Modifier
                .padding(insetsPadding),
            onDismissRequest = onDismissRequest,
            title = {
                Text(
                    text = stringResource(R.string.hide_chat),
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.hide_chat_enter_message_explain),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissRequest()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.ok),
                    )
                }
            },
        )
    }
}

@Composable
@PreviewLightDark
private fun Preview_ConversationScreenContent_Contact() {
    ThreemaThemePreview {
        ConversationScreenContent(
            modifier = Modifier,
            conversationId = ContactConversationId(
                identity = PreviewData.IDENTITY_OTHER_1.value,
            ),
            messagesFlow = PreviewData.previewConversationMessagesFlow,
            conversationUnreadState = null,
            onClickBack = {},
            state = ConversationScreenState(
                conversationId = ContactConversationId(
                    identity = PreviewData.IDENTITY_OTHER_1.value,
                ),
                hasInitialFocus = false,
                text = "",
                secureConversationState = SecureConversationState.Public,
                receiverState = ConversationReceiverState.Contact(
                    showIdentityTypeBadge = false,
                    displayName = "Contact Name",
                    verificationLevel = VerificationLevel.FULLY_VERIFIED,
                    workVerificationLevel = WorkVerificationLevel.NONE,
                    avatarIteration = AvatarIteration.initial,
                    availabilityStatus = AvailabilityStatus.Busy(),
                ),
            ),
            avatarBitmapProvider = { null },
            onClickHeaderContent = {},
            onTextChange = {},
        )
    }
}

@Composable
@Preview
private fun Preview_ConversationScreenContent_Group() {
    ThreemaThemePreview {
        ConversationScreenContent(
            modifier = Modifier,
            conversationId = GroupConversationId(
                groupDatabaseId = 1L,
            ),
            messagesFlow = PreviewData.previewConversationMessagesFlow,
            conversationUnreadState = null,
            onClickBack = {},
            state = ConversationScreenState(
                conversationId = GroupConversationId(
                    groupDatabaseId = 1L,
                ),
                hasInitialFocus = false,
                text = "",
                receiverState = ConversationReceiverState.Group(
                    userIsMember = true,
                    displayName = GroupDisplayName.Defined("Group Name"),
                    members = "Member1, Member2, Member3",
                    avatarIteration = AvatarIteration.initial,
                ),
                secureConversationState = SecureConversationState.Public,
            ),
            avatarBitmapProvider = { null },
            onClickHeaderContent = {},
            onTextChange = {},
        )
    }
}

@Composable
@Preview
private fun Preview_ConversationScreenContent_DistributionList() {
    ThreemaThemePreview {
        ConversationScreenContent(
            modifier = Modifier,
            conversationId = GroupConversationId(
                groupDatabaseId = 1L,
            ),
            messagesFlow = PreviewData.previewConversationMessagesFlow,
            conversationUnreadState = null,
            onClickBack = {},
            state = ConversationScreenState(
                conversationId = GroupConversationId(
                    groupDatabaseId = 1L,
                ),
                hasInitialFocus = false,
                text = "",
                receiverState = ConversationReceiverState.DistributionList(
                    displayName = "Distribution List",
                    members = "Member1, Member2, Member3",
                    isAdHoc = false,
                ),
                secureConversationState = SecureConversationState.Public,
            ),
            avatarBitmapProvider = { null },
            onClickHeaderContent = {},
            onTextChange = {},
        )
    }
}

@Composable
@Preview
private fun Preview_ConversationScreenContent_DistributionList_AdHoc() {
    ThreemaThemePreview {
        ConversationScreenContent(
            modifier = Modifier,
            conversationId = GroupConversationId(
                groupDatabaseId = 1L,
            ),
            messagesFlow = PreviewData.previewConversationMessagesFlow,
            conversationUnreadState = null,
            onClickBack = {},
            state = ConversationScreenState(
                conversationId = GroupConversationId(
                    groupDatabaseId = 1L,
                ),
                hasInitialFocus = false,
                text = "",
                receiverState = ConversationReceiverState.DistributionList(
                    displayName = "Ad Hoc",
                    members = "Member1, Member2, Member3",
                    isAdHoc = true,
                ),
                secureConversationState = SecureConversationState.Public,
            ),
            avatarBitmapProvider = { null },
            onClickHeaderContent = {},
            onTextChange = {},
        )
    }
}

@Composable
@Preview
private fun Preview_ConversationScreenContent_UnknownReceiver() {
    ThreemaThemePreview {
        ConversationScreenContent(
            modifier = Modifier,
            conversationId = ContactConversationId(
                identity = "*UNKNOWN",
            ),
            messagesFlow = PreviewData.previewConversationMessagesFlow,
            conversationUnreadState = null,
            onClickBack = {},
            state = ConversationScreenState(
                conversationId = ContactConversationId(
                    identity = "*UNKNOWN",
                ),
                hasInitialFocus = false,
                text = "",
                receiverState = ConversationReceiverState.Unknown,
                secureConversationState = SecureConversationState.Public,
            ),
            avatarBitmapProvider = { null },
            onClickHeaderContent = {},
            onTextChange = {},
        )
    }
}

@Composable
@Preview
private fun Preview_MissingAppLockContent() {
    ThreemaThemePreview {
        MissingAppLockContent(
            onDismissRequest = {},
        )
    }
}
