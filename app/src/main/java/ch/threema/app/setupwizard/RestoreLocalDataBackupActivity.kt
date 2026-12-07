package ch.threema.app.setupwizard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.launch
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.unit.dp
import ch.threema.android.buildActivityIntent
import ch.threema.android.getSerializableExtraCompat
import ch.threema.android.permissions.NotificationPermissionContract
import ch.threema.app.R
import ch.threema.app.activities.ThreemaActivity
import ch.threema.app.activities.wizard.WizardBackupRestoreActivity
import ch.threema.app.compose.common.BlockScreenCapture
import ch.threema.app.compose.common.ScreenContentContainer
import ch.threema.app.compose.common.appbars.AppBar
import ch.threema.app.compose.common.appbars.NavigationIcon
import ch.threema.app.compose.common.buttons.TextButtonPrimary
import ch.threema.app.compose.common.buttons.primary.ButtonPrimary
import ch.threema.app.compose.common.extensions.get
import ch.threema.app.compose.common.loading.FullScreenLoadingIndicator
import ch.threema.app.compose.common.spacer.SpacerRemainingVertical
import ch.threema.app.compose.common.spacer.SpacerVertical
import ch.threema.app.compose.common.surface.RoundedCornerSurface
import ch.threema.app.compose.common.text.ThemedText
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.ThreemaTheme
import ch.threema.app.compose.theme.color.BrandGreyColors
import ch.threema.app.compose.theme.dimens.GridUnit
import ch.threema.app.framework.EventHandler
import ch.threema.app.framework.WithViewState
import ch.threema.app.home.HomeActivity
import ch.threema.app.setupwizard.RestoreLocalDataBackupViewState.Restoring.Status
import ch.threema.app.setupwizard.components.BackupPasswordTextField
import ch.threema.app.utils.logScreenVisibility
import ch.threema.base.utils.getThreemaLogger
import java.io.File
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

private val logger = getThreemaLogger("RestoreLocalDataBackupActivity")

class RestoreLocalDataBackupActivity : ThreemaActivity() {
    init {
        logScreenVisibility(logger)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) {
            return
        }

        setContent {
            val viewModel = koinViewModel<RestoreLocalDataBackupViewModel> {
                parametersOf(intent.getSerializableExtraCompat<File>(EXTRA_BACKUP_FILE))
            }
            val notificationPermissionLauncher = rememberLauncherForActivityResult(NotificationPermissionContract()) {
                // We start the restore regardless of whether the permission was granted, as it isn't strictly needed for the restore.
                // The user will be prompted again later when the app is fully set up.
                viewModel.onNotificationPermissionRequestReturned()
            }
            EventHandler(viewModel) { event ->
                when (event) {
                    RestoreLocalDataBackupViewModelEvent.Finish -> finish()
                    RestoreLocalDataBackupViewModelEvent.RequestNotificationPermission -> {
                        notificationPermissionLauncher.launch()
                    }
                    RestoreLocalDataBackupViewModelEvent.ReturnToBackupSelection -> {
                        val intent = WizardBackupRestoreActivity.createIntent(this)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(intent)
                        finish()
                    }
                    RestoreLocalDataBackupViewModelEvent.RestartApp -> {
                        val intent = HomeActivity.createIntent(this)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(intent)
                        finish()
                    }
                }
            }
            ThreemaTheme {
                RestoreLocalDataBackupScreen(
                    viewModel = viewModel,
                )
            }
        }
    }

    companion object {
        private const val EXTRA_BACKUP_FILE = "backup_file"

        @JvmStatic
        fun createIntent(context: Context, backupFile: File? = null) = buildActivityIntent<RestoreLocalDataBackupActivity>(context) {
            putExtra(EXTRA_BACKUP_FILE, backupFile)
        }
    }
}

@Composable
private fun RestoreLocalDataBackupScreen(
    viewModel: RestoreLocalDataBackupViewModel,
) {
    BackHandler(onBack = viewModel::onClickBack)
    WithViewState(viewModel) { state ->
        BlockScreenCapture(enabled = state?.isSensitive == true)
        RestoreLocalDataBackupScreenContent(
            state = state,
            onClickBack = viewModel::onClickBack,
            onClickProceed = viewModel::onClickProceed,
            onChangePasswordInput = viewModel::onChangePasswordInput,
            onDismissAbortDialog = viewModel::onDismissAbortDialog,
            onConfirmAbortDialog = viewModel::onConfirmAbortDialog,
            onClickTryAgain = viewModel::onClickTryAgain,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoreLocalDataBackupScreenContent(
    state: RestoreLocalDataBackupViewState?,
    onClickBack: () -> Unit,
    onClickProceed: () -> Unit,
    onChangePasswordInput: (String) -> Unit,
    onDismissAbortDialog: () -> Unit,
    onConfirmAbortDialog: () -> Unit,
    onClickTryAgain: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets
            .safeDrawing
            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
        topBar = {
            val colors = TopAppBarDefaults.topAppBarColors()
            AppBar(
                colors = colors.copy(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
                navigationIcon = if (state?.isAbortable == true) {
                    NavigationIcon.close(
                        containerColor = colors.containerColor,
                        onClick = onClickBack,
                    )
                } else {
                    NavigationIcon.back(
                        containerColor = colors.containerColor,
                        onClick = onClickBack,
                    )
                },
                scrollBehavior = scrollBehavior,
                showConnectionIndicator = false,
            )
        },
    ) { contentPadding ->
        if (state == null) {
            FullScreenLoadingIndicator(contentPadding)
            return@Scaffold
        }
        ScreenContentContainer(
            contentPadding = contentPadding,
            scrollState = rememberStateSpecificScrollState(state),
            modifier = Modifier.padding(bottom = GridUnit.x2),
        ) {
            StepHeader(state)

            SpacerVertical(GridUnit.x2)

            when (state) {
                is RestoreLocalDataBackupViewState.EnterPassword -> {
                    EnterPasswordContent(
                        state = state,
                        onClickProceed = onClickProceed,
                        onChangePasswordInput = onChangePasswordInput,
                    )
                }
                is RestoreLocalDataBackupViewState.Restoring -> {
                    if (state.showAbortDialog) {
                        AbortDialog(
                            onDismiss = onDismissAbortDialog,
                            onConfirm = onConfirmAbortDialog,
                        )
                    }
                    RestoringContent(
                        state = state,
                        onClickCancel = onClickBack,
                    )
                }
                RestoreLocalDataBackupViewState.Done -> {
                    DoneContent(
                        onClickProceed = onClickProceed,
                    )
                }
                is RestoreLocalDataBackupViewState.Failure -> {
                    FailureContent(
                        state = state,
                        onClickTryAgain = onClickTryAgain,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberStateSpecificScrollState(state: RestoreLocalDataBackupViewState): ScrollState =
    rememberSaveable(state, saver = ScrollState.Saver) {
        ScrollState(initial = 0)
    }

@Composable
private fun StepHeader(
    state: RestoreLocalDataBackupViewState,
) {
    val iconRes = when (state) {
        is RestoreLocalDataBackupViewState.EnterPassword -> R.drawable.ic_key_filled
        is RestoreLocalDataBackupViewState.Restoring -> R.drawable.ic_refresh_white_24dp
        RestoreLocalDataBackupViewState.Done -> R.drawable.ic_check_circle
        is RestoreLocalDataBackupViewState.Failure -> R.drawable.ic_error_rounded
    }
    val title = when (state) {
        is RestoreLocalDataBackupViewState.EnterPassword -> stringResource(R.string.local_data_backup_restore_enter_your_recovery_key_title)
        is RestoreLocalDataBackupViewState.Restoring -> stringResource(R.string.local_data_backup_restore_restoring_backup_title)
        RestoreLocalDataBackupViewState.Done -> stringResource(R.string.local_data_backup_restore_restoring_complete_title)
        is RestoreLocalDataBackupViewState.Failure -> stringResource(R.string.local_data_backup_restore_restoring_failed_title)
    }
    Column(
        modifier = Modifier
            .padding(horizontal = GridUnit.x1)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            modifier = Modifier
                .background(color = MaterialTheme.colorScheme.primary, shape = CircleShape)
                .padding(12.dp)
                .size(24.dp),
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
        )

        SpacerVertical(GridUnit.x1_5)

        ThemedText(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ColumnScope.EnterPasswordContent(
    state: RestoreLocalDataBackupViewState.EnterPassword,
    onClickProceed: () -> Unit,
    onChangePasswordInput: (String) -> Unit,
) {
    val horizontalPaddingModifier = Modifier.padding(horizontal = GridUnit.x3)

    Headline(
        modifier = horizontalPaddingModifier,
        headline = stringResource(R.string.local_data_backup_restore_enter_your_recovery_key_subtitle),
    )

    SpacerVertical(GridUnit.x2)

    PasswordInput(
        modifier = horizontalPaddingModifier,
        value = state.passwordInput,
        onChangeValue = onChangePasswordInput,
        onSubmit = onClickProceed,
    )

    SpacerRemainingVertical(minHeight = GridUnit.x3)

    ButtonPrimary(
        modifier = horizontalPaddingModifier
            .fillMaxWidth(),
        onClick = onClickProceed,
        enabled = state.continueButtonEnabled,
        text = stringResource(R.string.label_continue),
    )
}

@Composable
private fun Headline(
    modifier: Modifier,
    headline: String,
) {
    ThemedText(
        modifier = Modifier
            .fillMaxWidth()
            .then(modifier),
        text = headline,
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun PasswordInput(
    modifier: Modifier,
    value: String,
    onChangeValue: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    RoundedCornerSurface(
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(GridUnit.x2),
        ) {
            ThemedText(
                text = stringResource(R.string.local_data_backup_restore_recovery_key_label),
                style = MaterialTheme.typography.bodyLarge,
                color = BrandGreyColors.dynamicGrey700,
            )

            SpacerVertical(GridUnit.x1_5)

            BackupPasswordTextField(
                modifier = Modifier.fillMaxWidth(),
                value = value,
                onChangeValue = onChangeValue,
                onSubmit = onSubmit,
            )
        }
    }
}

@Composable
private fun ColumnScope.RestoringContent(
    state: RestoreLocalDataBackupViewState.Restoring,
    onClickCancel: () -> Unit,
) {
    val horizontalPaddingModifier = Modifier.padding(horizontal = GridUnit.x3)

    Headline(
        modifier = horizontalPaddingModifier,
        headline = stringResource(R.string.local_data_backup_restore_restoring_backup_subtitle),
    )

    SpacerVertical(GridUnit.x2)

    ProgressBox(
        modifier = horizontalPaddingModifier,
        preparingStatus = state.progress.preparingStatus,
        chatsStatus = state.progress.chatsStatus,
        mediaFilesStatus = state.progress.mediaFilesStatus,
        finalizingStatus = state.progress.finalizingStatus,
    )

    SpacerVertical(GridUnit.x1)

    ThemedText(
        modifier = horizontalPaddingModifier,
        text = stringResource(R.string.local_data_backup_restore_do_not_close_app_info),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    SpacerRemainingVertical(minHeight = GridUnit.x2)

    TextButtonPrimary(
        modifier = horizontalPaddingModifier
            .fillMaxWidth(),
        onClick = onClickCancel,
        text = stringResource(R.string.cancel),
    )
}

@Composable
private fun AbortDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = onConfirm,
            ) {
                Text(text = stringResource(R.string.ok))
            }
        },
        text = {
            Text(stringResource(R.string.local_data_backup_restore_abort_dialog_message))
        },
    )
}

@Composable
private fun ProgressBox(
    modifier: Modifier,
    preparingStatus: Status,
    chatsStatus: Status,
    mediaFilesStatus: Status,
    finalizingStatus: Status,
) {
    RoundedCornerSurface(
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(GridUnit.x2),
            verticalArrangement = Arrangement.spacedBy(GridUnit.x1),
        ) {
            ProgressRow(
                title = stringResource(R.string.local_data_backup_restore_preparing_status),
                status = preparingStatus,
            )
            ProgressRow(
                title = stringResource(R.string.local_data_backup_restore_chats_status),
                status = chatsStatus,
            )
            ProgressRow(
                title = stringResource(R.string.local_data_backup_restore_media_files_status),
                status = mediaFilesStatus,
            )
            ProgressRow(
                title = stringResource(R.string.local_data_backup_restore_finalizing_backup_status),
                status = finalizingStatus,
            )
        }
    }
}

@Composable
private fun ProgressRow(
    title: String,
    status: Status,
) {
    val iconBackgroundColor = when (status) {
        Status.WAITING -> colorResource(R.color.brand_grey_300)
        Status.IN_PROGRESS -> colorResource(R.color.status_foreground_info)
        Status.DONE -> colorResource(R.color.status_foreground_success)
    }
    val statusText = when (status) {
        Status.WAITING -> stringResource(R.string.local_data_backup_status_waiting)
        Status.IN_PROGRESS -> stringResource(R.string.local_data_backup_status_in_progress)
        Status.DONE -> stringResource(R.string.local_data_backup_status_done)
    }
    val statusTextColor = when (status) {
        Status.WAITING,
        Status.IN_PROGRESS,
        -> BrandGreyColors.dynamicGrey400
        Status.DONE -> MaterialTheme.colorScheme.onSurface
    }
    val iconRes = when (status) {
        Status.WAITING,
        Status.IN_PROGRESS,
        -> null
        Status.DONE -> R.drawable.ic_check
    }
    val iconModifier = Modifier
        .background(color = iconBackgroundColor, shape = CircleShape)
        .padding(6.dp)
        .size(22.dp)
    Row(
        horizontalArrangement = Arrangement.spacedBy(GridUnit.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                modifier = iconModifier,
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = colorResource(R.color.on_status_foreground),
            )
        } else {
            CircularProgressIndicator(
                modifier = iconModifier,
                strokeWidth = 2.dp,
                color = colorResource(R.color.on_status_foreground),
            )
        }
        Column {
            ThemedText(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            ThemedText(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = statusTextColor,
            )
        }
    }
}

@Composable
private fun ColumnScope.DoneContent(
    onClickProceed: () -> Unit,
) {
    val horizontalPaddingModifier = Modifier.padding(horizontal = GridUnit.x3)

    Headline(
        modifier = horizontalPaddingModifier,
        headline = stringResource(R.string.local_data_backup_restore_restoring_complete_subtitle),
    )

    SpacerVertical(GridUnit.x2)

    ProgressBox(
        modifier = horizontalPaddingModifier,
        preparingStatus = Status.DONE,
        chatsStatus = Status.DONE,
        mediaFilesStatus = Status.DONE,
        finalizingStatus = Status.DONE,
    )

    SpacerRemainingVertical(minHeight = GridUnit.x3)

    ButtonPrimary(
        modifier = horizontalPaddingModifier
            .fillMaxWidth(),
        onClick = onClickProceed,
        text = stringResource(R.string.label_continue),
    )
}

@Composable
private fun ColumnScope.FailureContent(
    state: RestoreLocalDataBackupViewState.Failure,
    onClickTryAgain: () -> Unit,
) {
    val horizontalPaddingModifier = Modifier.padding(horizontal = GridUnit.x3)

    Headline(
        modifier = horizontalPaddingModifier,
        headline = state.errorMessage
            ?.get()
            ?: stringResource(R.string.local_data_backup_restore_restoring_failed_subtitle),
    )

    SpacerRemainingVertical(minHeight = GridUnit.x1)

    ButtonPrimary(
        modifier = horizontalPaddingModifier
            .fillMaxWidth(),
        onClick = onClickTryAgain,
        text = stringResource(R.string.try_again),
    )
}

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun RestoreLocalDataBackupScreenContent_EnterPassword() {
    RestoreLocalDataBackupScreenContent_Preview(
        state = RestoreLocalDataBackupViewState.EnterPassword(
            passwordInput = "ABCD12",
        ),
    )
}

@Composable
private fun RestoreLocalDataBackupScreenContent_Preview(state: RestoreLocalDataBackupViewState) {
    RestoreLocalDataBackupScreenContent(
        state = state,
        onClickBack = {},
        onClickProceed = {},
        onChangePasswordInput = {},
        onDismissAbortDialog = {},
        onConfirmAbortDialog = {},
        onClickTryAgain = {},
    )
}

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun RestoreLocalDataBackupScreenContent_Restoring() {
    RestoreLocalDataBackupScreenContent_Preview(
        state = RestoreLocalDataBackupViewState.Restoring(
            progress = RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.DONE,
                chatsStatus = Status.IN_PROGRESS,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
        ),
    )
}

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun RestoreLocalDataBackupScreenContent_Done() {
    RestoreLocalDataBackupScreenContent_Preview(
        state = RestoreLocalDataBackupViewState.Done,
    )
}

@PreviewLightDark
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun RestoreLocalDataBackupScreenContent_Failure() {
    RestoreLocalDataBackupScreenContent_Preview(
        state = RestoreLocalDataBackupViewState.Failure(
            errorMessage = null,
        ),
    )
}
