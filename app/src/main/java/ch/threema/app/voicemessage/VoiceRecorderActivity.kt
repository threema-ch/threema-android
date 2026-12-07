package ch.threema.app.voicemessage

import android.Manifest
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.launch
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ch.threema.android.ToastDuration
import ch.threema.android.permissions.BluetoothPermissionContract
import ch.threema.android.showToast
import ch.threema.app.R
import ch.threema.app.activities.ThreemaActivity
import ch.threema.app.compose.common.InhibitAppLock
import ch.threema.app.compose.common.buttons.ThreemaIconButton
import ch.threema.app.compose.common.buttons.ThreemaIconButtonPrimary
import ch.threema.app.compose.common.spacer.SpacerRemainingHorizontal
import ch.threema.app.compose.preview.PreviewThreemaAll
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.ThreemaTheme
import ch.threema.app.compose.theme.color.BrandGreyColors
import ch.threema.app.compose.theme.dimens.GridUnit
import ch.threema.app.dialogs.GenericAlertDialog
import ch.threema.app.dialogs.GenericAlertDialog.DialogClickListener
import ch.threema.app.dialogs.SimpleStringAlertDialog
import ch.threema.app.framework.WithViewState
import ch.threema.app.utils.ConfigUtils
import ch.threema.app.utils.IntentDataUtil
import ch.threema.app.utils.logScreenVisibility
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.toHMMSS
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

private val logger = getThreemaLogger("VoiceRecorderActivity")

class VoiceRecorderActivity : ThreemaActivity() {
    init {
        logScreenVisibility(logger)
    }

    private val isLandscape = mutableStateOf(false)

    private val viewModel: VoiceRecorderViewModel by viewModel {
        parametersOf(
            IntentDataUtil.getMessageReceiverFromIntent(this, intent)!!,
            wasRestored,
        )
    }

    private var wasRestored = false

    private val bluetoothPermissionLauncher = registerForActivityResult(BluetoothPermissionContract()) {
        viewModel.onBtPermissionResult()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) {
            return
        }
        if (intent == null) {
            logger.error("Missing intent")
            finish()
            return
        }

        wasRestored = savedInstanceState != null

        isLandscape.value = ConfigUtils.isLandscape(this)
        setContent {
            BackHandler {
                showDiscardConfirmationDialog()
            }
            WithViewState(viewModel) { state ->
                state?.let { currentState ->
                    InhibitAppLock(currentState.isMediaActive)
                    ThreemaTheme {
                        VoiceRecorderScreen(
                            state = currentState,
                            isLandscape = isLandscape.value,
                            onDelete = viewModel::onClickDiscard,
                            onStop = viewModel::onClickStopRecording,
                            onPlay = viewModel::onTogglePlayPause,
                            onSend = viewModel::onClickSend,
                            onScrubStart = viewModel::onClickPausePlayback,
                            onScrubEnd = viewModel::seekPlaybackTo,
                            onBluetoothToggle = viewModel::onClickBluetoothToggle,
                        )
                    }
                }
            }
        }

        // keep screen on during recording
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (BluetoothPermissionContract.isPermissionGranted(this)) {
            viewModel.onBtPermissionResult()
        } else if (ActivityCompat.shouldShowRequestPermissionRationale(
                this,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
        ) {
            SimpleStringAlertDialog.newInstance(
                R.string.voip_bluetooth,
                R.string.permission_bluetooth_connect_required,
            ).setOnDismissRunnable {
                // The dialog is also dismissed when the activity is destroyed, in which case the launcher
                // is no longer registered and launching it would crash.
                if (lifecycle.currentState != Lifecycle.State.DESTROYED) {
                    bluetoothPermissionLauncher.launch()
                }
            }.show(supportFragmentManager)
        } else {
            bluetoothPermissionLauncher.launch()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(state = Lifecycle.State.STARTED) {
                launch {
                    viewModel.events.collect(::handleScreenEvent)
                }
            }
        }
    }

    private fun handleScreenEvent(event: VoiceRecorderViewModelEvent) {
        when (event) {
            is VoiceRecorderViewModelEvent.FailedToCreateAudioOutputFile -> {
                showToast(R.string.recording_canceled, ToastDuration.LONG)
                finish()
            }

            VoiceRecorderViewModelEvent.FailedToOpenAudioRecorder -> {
                showToast(R.string.recording_canceled, ToastDuration.LONG)
                finish()
            }

            VoiceRecorderViewModelEvent.FailedToPlayRecording -> {
                showToast(R.string.an_error_occurred)
            }

            VoiceRecorderViewModelEvent.RecorderReachedMaxDuration -> {
                showSendConfirmationDialog()
            }

            VoiceRecorderViewModelEvent.RecorderReachedMaxFileSize -> {
                showSendConfirmationDialog()
            }

            VoiceRecorderViewModelEvent.RecorderError -> {
                showToast(R.string.recording_canceled, ToastDuration.LONG)
                viewModel.onClickStopRecording()
                finish()
            }

            VoiceRecorderViewModelEvent.Sent -> {
                finish()
            }

            VoiceRecorderViewModelEvent.FailedToDetermineDuration -> {
                showToast(R.string.unable_to_determine_recording_length, ToastDuration.LONG)
            }

            VoiceRecorderViewModelEvent.ConfirmationRequiredToDiscard -> {
                showDiscardConfirmationDialog()
            }

            VoiceRecorderViewModelEvent.Discarded -> {
                finish()
            }
        }
    }

    private fun showSendConfirmationDialog() {
        GenericAlertDialog.newInstance(
            /* title = */
            R.string.recording_stopped_title,
            /* message = */
            R.string.recording_stopped_message,
            /* positive = */
            R.string.yes,
            /* negative = */
            R.string.no,
            /* cancelable = */
            false,
        ).apply {
            setCallback(
                object : DialogClickListener {
                    override fun onYes(tag: String?, data: Any?) {
                        viewModel.onClickSend()
                    }

                    override fun onNo(tag: String?, data: Any?) {
                        viewModel.onClickStopRecording()
                        finish()
                    }
                },
            )
        }.show(supportFragmentManager)
    }

    private fun showDiscardConfirmationDialog() {
        GenericAlertDialog.newInstance(
            /* title = */
            R.string.cancel_recording,
            /* message = */
            R.string.cancel_recording_message,
            /* positive = */
            R.string.yes,
            /* negative = */
            R.string.no,
            /* cancelable = */
            false,
        ).apply {
            setCallback { _, _ ->
                viewModel.onClickDiscard(force = true)
            }
        }.show(supportFragmentManager)
    }

    override fun onPause() {
        super.onPause()
        logger.debug("onPause - isChangingConfigurations: {}", isChangingConfigurations)
        if (!isChangingConfigurations) {
            viewModel.onPause()
        }
    }

    override fun onDestroy() {
        logger.debug("onDestroy - isChangingConfigurations: {}", isChangingConfigurations)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.fast_fade_in, R.anim.fast_fade_out)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig) // keeps base-class day/night handling
        isLandscape.value = ConfigUtils.isLandscape(this)
    }
}

@Composable
private fun VoiceRecorderScreen(
    state: VoiceRecorderScreenState,
    isLandscape: Boolean,
    onDelete: () -> Unit,
    onStop: () -> Unit,
    onPlay: () -> Unit,
    onSend: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubEnd: (position: Float) -> Unit,
    onBluetoothToggle: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colorResource(R.color.transparent_activity_overlay)),
    ) {
        AudioBar(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(if (isLandscape) 0.9f else 1f),
            state = state,
            onDelete = onDelete,
            onStop = onStop,
            onPlay = onPlay,
            onSend = onSend,
            onScrubStart = onScrubStart,
            onScrubEnd = onScrubEnd,
            onBluetoothToggle = onBluetoothToggle,
        )
    }
}

@Composable
private fun AudioBar(
    modifier: Modifier = Modifier,
    state: VoiceRecorderScreenState,
    onDelete: () -> Unit,
    onStop: () -> Unit,
    onPlay: () -> Unit,
    onSend: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubEnd: (position: Float) -> Unit,
    onBluetoothToggle: () -> Unit,
) {
    val invisible = if (state.isRecordMediaState) Modifier else Modifier.alpha(0f)
    val iconSize = 32.dp

    Surface(
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(
            topStart = GridUnit.x2,
            topEnd = GridUnit.x2,
        ),
    ) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
        ) {
            if (state.mediaState is MediaState.Playback) {
                SeekBar(
                    recordDuration = state.duration,
                    currentPosition = state.mediaState.currentPosition,
                    onScrubStart = onScrubStart,
                    onScrubEnd = onScrubEnd,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(GridUnit.x7)
                    .padding(GridUnit.x1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DeleteButton(
                    onClick = onDelete,
                    contentDescription = stringResource(R.string.discard),
                    size = iconSize,
                )
                if (state.isRecordMediaState) {
                    DividerRow()
                    StopRecordingButton(
                        onClick = onStop,
                        contentDescription = stringResource(R.string.stop),
                        size = iconSize,
                    )
                }

                DividerRow()
                PlayButton(
                    icon = when (state.mediaState) {
                        is MediaState.Record -> {
                            if (state.mediaState.isRecording) R.drawable.ic_pause else R.drawable.ic_record
                        }

                        is MediaState.FinishedRecording -> R.drawable.ic_play
                        is MediaState.Playback -> {
                            if (state.mediaState.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
                        }
                    },
                    onClick = onPlay,
                    contentDescription = stringResource(
                        when (state.mediaState) {
                            is MediaState.Record -> {
                                if (state.mediaState.isRecording) R.string.pause else R.string.continue_recording
                            }

                            is MediaState.FinishedRecording -> R.string.play
                            is MediaState.Playback -> {
                                if (state.mediaState.isPlaying) R.string.pause else R.string.play
                            }
                        },
                    ),
                    size = iconSize,
                    tint = when (state.mediaState) {
                        is MediaState.Record -> {
                            if (state.mediaState.isRecording) LocalContentColor.current else Color.Unspecified
                        }

                        else -> LocalContentColor.current
                    },
                )
                if (!state.isRecordMediaState) {
                    DividerRow(modifier = invisible)
                    StopRecordingButton(
                        modifier = invisible,
                        enabled = false,
                        onClick = onStop,
                        contentDescription = stringResource(R.string.stop),
                        size = iconSize,
                    )
                }
                RecordInfo(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    duration = if (state.isRecordMediaState) state.duration else state.currentPosition,
                    isRecording = state.isRecording,
                    isPlaying = state.isPlaying,
                )
                if (state.isBluetoothDeviceConnected && state.isRecordMediaState) {
                    val bluetoothIcon = when (state.scoAudioState) {
                        AudioManager.SCO_AUDIO_STATE_CONNECTED -> R.drawable.ic_bluetooth_connected
                        AudioManager.SCO_AUDIO_STATE_CONNECTING -> R.drawable.ic_bluetooth_searching_outline
                        else -> R.drawable.ic_bluetooth_disabled
                    }
                    ThreemaIconButton(
                        icon = bluetoothIcon,
                        onClick = onBluetoothToggle,
                        contentDescription = stringResource(R.string.voip_bluetooth),
                        size = iconSize,
                    )
                }
                SpacerRemainingHorizontal()
                SendButton(
                    onClick = onSend,
                    contentDescription = stringResource(R.string.send),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(
    modifier: Modifier = Modifier,
    recordDuration: Duration,
    currentPosition: Duration,
    onScrubStart: () -> Unit,
    onScrubEnd: (position: Float) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val isDragged by interaction.collectIsDraggedAsState()
    val recordDurationMs = recordDuration.inWholeMilliseconds
    val actualPosition = if (recordDurationMs > 0) currentPosition.inWholeMilliseconds.toFloat() / recordDurationMs else 0f
    var scrubPosition by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(interaction) {
        interaction.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> onScrubStart()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp),
    ) {
        Slider(
            interactionSource = interaction,
            value = if (isDragged) scrubPosition else actualPosition,
            onValueChange = { value ->
                scrubPosition = value
                onScrubEnd(value)
            },
            onValueChangeFinished = { onScrubEnd(scrubPosition) },
            thumb = {
                Box(
                    modifier = Modifier.size(30.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val animatedHaloSize by animateDpAsState(
                        targetValue = if (isDragged) 26.dp else 0.dp,
                        label = "size",
                    )
                    Box(
                        modifier = Modifier
                            .size(animatedHaloSize)
                            .clip(CircleShape)
                            .alpha(if (isDragged) 0.6f else 0f)
                            .background(BrandGreyColors.dynamicGrey400),
                    )

                    val animatedMainSize by animateDpAsState(
                        targetValue = if (isDragged) 20.dp else 13.dp,
                        label = "size",
                    )
                    Box(
                        modifier = Modifier
                            .size(animatedMainSize)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            },
            track = { sliderState ->
                val fraction by remember {
                    derivedStateOf {
                        (sliderState.value - sliderState.valueRange.start) / (sliderState.valueRange.endInclusive - sliderState.valueRange.start)
                    }
                }

                Box(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .align(Alignment.CenterStart)
                            .height(4.dp)
                            .background(
                                color = MaterialTheme.colorScheme.primary,
                                shape = CircleShape,
                            ),
                    )
                    Box(
                        Modifier
                            .fillMaxWidth(1f - fraction)
                            .align(Alignment.CenterEnd)
                            .height(4.dp)
                            .background(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = CircleShape,
                            ),
                    )
                }
            },
        )
    }
}

@Composable
private fun DividerRow(modifier: Modifier = Modifier) {
    VerticalDivider(
        modifier = modifier.padding(horizontal = 4.dp),
        color = colorResource(R.color.voice_recorder_divider),
    )
}

@Composable
private fun DeleteButton(
    onClick: () -> Unit,
    contentDescription: String,
    size: Dp = 40.dp,
) {
    ThreemaIconButton(
        icon = R.drawable.ic_delete_outline,
        onClick = onClick,
        contentDescription = contentDescription,
        size = size,
    )
}

@Composable
private fun StopRecordingButton(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    enabled: Boolean = true,
    contentDescription: String,
    size: Dp = 40.dp,
) {
    ThreemaIconButton(
        icon = R.drawable.ic_stop,
        modifier = modifier,
        onClick = onClick,
        contentDescription = contentDescription,
        enabled = enabled,
        size = size,
    )
}

@Composable
private fun PlayButton(
    icon: Int,
    onClick: () -> Unit,
    contentDescription: String,
    size: Dp = 40.dp,
    tint: Color,
) {
    ThreemaIconButton(
        icon = icon,
        onClick = onClick,
        contentDescription = contentDescription,
        size = size,
        tintIcon = tint,
    )
}

@Composable
private fun RecordInfo(
    modifier: Modifier = Modifier,
    duration: Duration,
    isRecording: Boolean,
    isPlaying: Boolean,
) {
    var isVisible by remember { mutableStateOf(false) }

    Surface(
        color = colorResource(R.color.voice_recorder_counter_background),
        shape = RoundedCornerShape(GridUnit.x1),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = 5.dp,
                vertical = 2.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = duration.toHMMSS(),
                fontSize = 22.sp,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = GridUnit.x0_5),
                maxLines = 1,
            )
            val icon = if (isRecording) R.drawable.ic_record else R.drawable.ic_play
            if (isRecording || isPlaying) {
                LaunchedEffect(Unit) {
                    isVisible = false
                    while (isActive) {
                        delay(600.milliseconds)
                        isVisible = !isVisible
                    }
                }
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier
                        .size(20.dp)
                        .visible(isVisible),
                )
            }
        }
    }
}

@Composable
private fun SendButton(
    onClick: () -> Unit,
    contentDescription: String,
) {
    ThreemaIconButtonPrimary(
        icon = R.drawable.ic_send,
        onClick = onClick,
        contentDescription = contentDescription,
    )
}

@PreviewThreemaAll
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
@Composable
private fun AudioBar_Preview_Playback() {
    val state = VoiceRecorderScreenState(
        mediaState = MediaState.Playback(
            file = File("/preview/voice.aac"),
            isPlaying = true,
            duration = 42.seconds,
            currentPosition = 10.seconds,
        ),
        scoAudioState = AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
        isBluetoothDeviceConnected = true,
    )
    AudioBar(
        state = state,
        onDelete = {},
        onStop = {},
        onPlay = {},
        onSend = {},
        onScrubStart = {},
        onScrubEnd = {},
        onBluetoothToggle = {},
    )
}

@PreviewThreemaAll
@PreviewWrapper(wrapper = ThreemaPreviewWrapper::class)
@Composable
private fun AudioBar_Preview() {
    val state = VoiceRecorderScreenState(
        mediaState = MediaState.Record(
            file = File("/preview/voice.aac"),
            isRecording = true,
            duration = 42.seconds,
        ),
        scoAudioState = AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
        isBluetoothDeviceConnected = true,
    )
    AudioBar(
        state = state,
        onDelete = {},
        onStop = {},
        onPlay = {},
        onSend = {},
        onScrubStart = {},
        onScrubEnd = {},
        onBluetoothToggle = {},
    )
}
