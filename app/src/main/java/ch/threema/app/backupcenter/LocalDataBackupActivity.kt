package ch.threema.app.backupcenter

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewWrapper
import ch.threema.android.buildActivityIntent
import ch.threema.app.BuildConfig
import ch.threema.app.R
import ch.threema.app.activities.ThreemaActivity
import ch.threema.app.compose.common.ClickableRowWithChevron
import ch.threema.app.compose.common.ScreenContentContainer
import ch.threema.app.compose.common.appbars.AppBar
import ch.threema.app.compose.common.appbars.NavigationIcon
import ch.threema.app.compose.common.buttons.primary.ButtonPrimary
import ch.threema.app.compose.common.dialogs.GenericInfoDialog
import ch.threema.app.compose.common.extensions.format
import ch.threema.app.compose.common.extensions.withSpacing
import ch.threema.app.compose.common.loading.FullScreenLoadingIndicator
import ch.threema.app.compose.common.spacer.SpacerRemainingVertical
import ch.threema.app.compose.common.spacer.SpacerVertical
import ch.threema.app.compose.common.surface.RoundedCornerSurface
import ch.threema.app.compose.common.text.ThemedText
import ch.threema.app.compose.common.time.rememberDateTimeFormatter
import ch.threema.app.compose.preview.PreviewData.INSTANT_1
import ch.threema.app.compose.preview.PreviewThreemaAll
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.ThreemaTheme
import ch.threema.app.compose.theme.color.BrandGreyColors
import ch.threema.app.compose.theme.dimens.GridUnit
import ch.threema.app.framework.EventHandler
import ch.threema.app.framework.WithViewState
import ch.threema.app.restrictions.AppRestrictions
import ch.threema.app.utils.logScreenVisibility
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.kiloBytes
import java.time.format.FormatStyle
import kotlin.getValue
import org.koin.android.ext.android.inject
import org.koin.androidx.compose.koinViewModel

private val logger = getThreemaLogger("LocalDataBackupActivity")

class LocalDataBackupActivity : ThreemaActivity() {
    init {
        logScreenVisibility(logger)
    }

    private val appRestrictions: AppRestrictions by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) {
            return
        }

        @Suppress("SimplifyBooleanWithConstants", "KotlinConstantConditions")
        if (!BuildConfig.CROSS_PLATFORM_BACKUPS_ENABLED || appRestrictions.isBackupsDisabled() || appRestrictions.isDataBackupsDisabled()) {
            finish()
            return
        }

        setContent {
            val viewModel = koinViewModel<LocalDataBackupViewModel>()
            EventHandler(viewModel, ::handleViewModelEvent)
            ThreemaTheme {
                LocalDataBackupScreen(
                    viewModel,
                    onClickBack = {
                        finish()
                    },
                    onClickCreateBackup = {
                        startActivity(CreateLocalDataBackupActivity.createIntent(this))
                    },
                )
            }
        }
    }

    private fun handleViewModelEvent(event: LocalDataBackupViewModelEvent) {
        when (event) {
            LocalDataBackupViewModelEvent.ProceedToBackupCreation -> {
                finish()
                startActivity(CreateLocalDataBackupActivity.createIntent(this))
            }
            is LocalDataBackupViewModelEvent.ShareBackup -> {
                val shareIntent = Intent(Intent.ACTION_SEND)
                    .setType(event.mimeType)
                    .putExtra(Intent.EXTRA_STREAM, event.uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(
                    Intent.createChooser(shareIntent, getText(R.string.share_via)),
                )
            }
        }
    }

    companion object {
        fun createIntent(context: Context) = buildActivityIntent<LocalDataBackupActivity>(context)
    }
}

@Composable
private fun LocalDataBackupScreen(
    viewModel: LocalDataBackupViewModel,
    onClickBack: () -> Unit,
    onClickCreateBackup: () -> Unit,
) {
    WithViewState(viewModel) { state ->
        LocalDataBackupScreenContent(
            state = state,
            onClickBack = onClickBack,
            onClickCreateBackup = onClickCreateBackup,
            onClickShare = viewModel::onClickShare,
            onRequestNewPassword = viewModel::onRequestNewPassword,
            onDismissShareErrorDialog = viewModel::onDismissShareErrorDialog,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalDataBackupScreenContent(
    state: LocalDataBackupViewState?,
    onClickBack: () -> Unit,
    onClickCreateBackup: () -> Unit,
    onClickShare: () -> Unit,
    onRequestNewPassword: () -> Unit,
    onDismissShareErrorDialog: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())

    var showNewPasswordDialog by rememberSaveable {
        mutableStateOf(false)
    }

    if (showNewPasswordDialog) {
        NewPasswordDialog(
            onConfirm = {
                showNewPasswordDialog = false
                onRequestNewPassword()
            },
            onDismiss = {
                showNewPasswordDialog = false
            },
        )
    }

    if (state?.shareErrorDialogVisible == true) {
        GenericInfoDialog(
            title = stringResource(R.string.error),
            message = stringResource(R.string.local_data_backup_share_error_file_not_found),
            onDismiss = onDismissShareErrorDialog,
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets
            .safeDrawing
            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
        topBar = {
            AppBar(
                title = stringResource(R.string.local_data_backup_title),
                navigationIcon = NavigationIcon.back(
                    onClick = onClickBack,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { contentPadding ->
        if (state == null) {
            FullScreenLoadingIndicator(contentPadding)
            return@Scaffold
        }
        ScreenContentContainer(
            contentPadding = contentPadding,
            modifier = Modifier.padding(vertical = GridUnit.x3),
        ) {
            val horizontalPaddingModifier = Modifier.padding(horizontal = GridUnit.x3)
            LastBackupDetails(
                modifier = horizontalPaddingModifier.fillMaxWidth(),
                lastBackupData = state.lastBackupData,
            )

            SpacerVertical(GridUnit.x2)

            RoundedCornerSurface(
                modifier = horizontalPaddingModifier.fillMaxWidth(),
            ) {
                Column {
                    ClickableRowWithChevron(
                        modifier = Modifier.padding(
                            horizontal = GridUnit.x2,
                            vertical = GridUnit.x1,
                        ),
                        title = stringResource(R.string.local_data_backup_share_backup),
                        onClick = onClickShare,
                    )
                    state.passwordSnippet?.let {
                        HorizontalDivider(
                            modifier = Modifier
                                .padding(horizontal = GridUnit.x2)
                                .alpha(0.1f),
                            color = BrandGreyColors.dynamicGrey700,
                        )

                        ClickableRowWithChevron(
                            modifier = Modifier.padding(
                                horizontal = GridUnit.x2,
                                vertical = GridUnit.x1,
                            ),
                            title = stringResource(R.string.local_data_backup_recovery_key),
                            subtitle = state.passwordSnippet,
                            onClick = {
                                showNewPasswordDialog = true
                            },
                        )
                    }
                }
            }

            SpacerRemainingVertical(minHeight = GridUnit.x1)

            ButtonPrimary(
                modifier = horizontalPaddingModifier
                    .fillMaxWidth(),
                onClick = onClickCreateBackup,
                text = stringResource(R.string.local_data_backup_create_backup_button),
            )
        }
    }
}

@Composable
private fun LastBackupDetails(
    modifier: Modifier,
    lastBackupData: LocalDataBackupViewState.LastBackupData?,
) {
    RoundedCornerSurface(
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(GridUnit.x2),
        ) {
            ThemedText(
                text = stringResource(R.string.local_data_backup_last_backup_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            SpacerVertical(GridUnit.x1)

            if (lastBackupData == null) {
                ThemedText(
                    text = stringResource(R.string.no_backup_yet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrandGreyColors.dynamicGrey400,
                )
                return@Column
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(GridUnit.x1),
            ) {
                LabeledRow(
                    label = stringResource(R.string.local_data_backup_date_and_time),
                ) {
                    val formatter = rememberDateTimeFormatter(FormatStyle.SHORT)
                    val formattedTime = formatter.format(lastBackupData.time)
                    Text(formattedTime)
                }
                LabeledRow(
                    label = stringResource(R.string.local_data_backup_size),
                ) {
                    Text(lastBackupData.size.format())
                }
                LabeledRow(
                    label = stringResource(R.string.local_data_backup_messages),
                ) {
                    Text(
                        text = stringResource(R.string.local_data_backup_included),
                        color = colorResource(R.color.material_green_700),
                    )
                }
                LabeledRow(
                    label = stringResource(R.string.local_data_backup_media),
                ) {
                    Text(
                        text = if (lastBackupData.mediaIncluded) {
                            stringResource(R.string.local_data_backup_included)
                        } else {
                            stringResource(R.string.local_data_backup_not_included)
                        },
                        color = if (lastBackupData.mediaIncluded) {
                            colorResource(R.color.material_green_700)
                        } else {
                            Color.Unspecified
                        },
                    )
                }
                LabeledRow(
                    label = stringResource(R.string.local_data_backup_location),
                ) {
                    Text(lastBackupData.location)
                }
            }
        }
    }
}

@Composable
private fun LabeledRow(label: String, content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween.withSpacing(GridUnit.x1),
    ) {
        val labelStyle = MaterialTheme.typography.titleMedium
        ThemedText(
            modifier = Modifier.padding(end = GridUnit.x1),
            text = label,
            style = labelStyle,
            fontWeight = FontWeight.Normal,
        )
        val contentStyle = MaterialTheme.typography.titleSmall
            .copy(
                lineHeight = labelStyle.lineHeight,
                color = MaterialTheme.colorScheme.outline,
                textAlign = TextAlign.End,
                fontWeight = FontWeight.Normal,
            )
        ProvideTextStyle(contentStyle) {
            Box(modifier = Modifier.weight(1f, fill = false)) {
                content()
            }
        }
    }
}

@Composable
private fun NewPasswordDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = onConfirm,
            ) {
                Text(text = stringResource(R.string.local_data_backup_new_password_dialog_confirm_button))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
            ) {
                Text(text = stringResource(R.string.cancel))
            }
        },
        title = {
            Text(stringResource(R.string.local_data_backup_new_password_dialog_title))
        },
        text = {
            Text(stringResource(R.string.local_data_backup_new_password_dialog_message))
        },
    )
}

@PreviewThreemaAll
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun LocalDataBackupScreenContent_Preview() {
    LocalDataBackupScreenContent(
        state = LocalDataBackupViewState(
            passwordSnippet = "ABCD…1234",
            lastBackupData = LocalDataBackupViewState.LastBackupData(
                time = INSTANT_1,
                size = 754.kiloBytes,
                mediaIncluded = false,
                location = "Threema Backups/BackupFile.dat",
            ),
        ),
        onClickBack = {},
        onClickCreateBackup = {},
        onClickShare = {},
        onRequestNewPassword = {},
        onDismissShareErrorDialog = {},
    )
}

@PreviewThreemaAll
@Composable
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
private fun LocalDataBackupScreenContent_NoBackup_Preview() {
    LocalDataBackupScreenContent(
        state = LocalDataBackupViewState(
            passwordSnippet = "ABCD…1234",
            lastBackupData = null,
        ),
        onClickBack = {},
        onClickCreateBackup = {},
        onClickShare = {},
        onRequestNewPassword = {},
        onDismissShareErrorDialog = {},
    )
}
