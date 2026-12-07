package ch.threema.app.voicemessage

import android.media.AudioManager
import com.google.errorprone.annotations.Immutable
import java.io.File
import kotlin.time.Duration

@Immutable
data class VoiceRecorderScreenState(
    val mediaState: MediaState,
    val scoAudioState: Int,
    val isBluetoothDeviceConnected: Boolean,
) {
    val isMediaActive: Boolean
        get() = mediaState is MediaState.Record || (mediaState is MediaState.Playback && mediaState.isPlaying)

    val isRecordMediaState: Boolean
        get() = when (mediaState) {
            is MediaState.Record -> true
            else -> false
        }

    val isPlaying: Boolean
        get() = (mediaState as? MediaState.Playback)?.isPlaying ?: false

    val isRecording: Boolean
        get() = when (val mediaState = mediaState) {
            is MediaState.Record -> mediaState.isRecording
            else -> false
        }

    val duration
        get() = when (val mediaState = mediaState) {
            is MediaState.Record, is MediaState.Playback -> mediaState.duration
            else -> Duration.ZERO
        }

    val currentPosition
        get() = when (val mediaState = mediaState) {
            is MediaState.Playback -> mediaState.currentPosition
            else -> Duration.ZERO
        }

    companion object {
        fun initial(file: File, isBluetoothDeviceConnected: Boolean) = VoiceRecorderScreenState(
            mediaState = MediaState.Record(
                file = file,
                isRecording = false,
                duration = Duration.ZERO,
            ),
            scoAudioState = AudioManager.SCO_AUDIO_STATE_DISCONNECTED,
            isBluetoothDeviceConnected = isBluetoothDeviceConnected,
        )
    }
}

@Immutable
sealed interface MediaState {

    val file: File
    val duration: Duration

    /**
     *  @param duration The current duration of the recorder (only accurate to one full second)
     */
    @Immutable
    data class Record(
        override val file: File,
        override val duration: Duration,
        val isRecording: Boolean,
    ) : MediaState

    @Immutable
    data class FinishedRecording(
        override val file: File,
        override val duration: Duration,
    ) : MediaState

    @Immutable
    data class Playback(
        override val file: File,
        override val duration: Duration,
        val isPlaying: Boolean,
        val currentPosition: Duration,
    ) : MediaState
}
