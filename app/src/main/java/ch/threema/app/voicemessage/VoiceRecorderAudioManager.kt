package ch.threema.app.voicemessage

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import ch.threema.android.checkGrantedPermission
import ch.threema.base.utils.getThreemaLogger

private val logger = getThreemaLogger("VoiceRecorderAudioManager")

class VoiceRecorderAudioManager(
    private val appContext: Context,
) {

    private var bluetoothStateReceiver: BroadcastReceiver? = null
    private val audioManager: AudioManager = appContext.getSystemService<AudioManager>()!!
    private var focusLostCallback: (() -> Unit)? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            focusLostCallback?.invoke()
        }
    }
    private var scoStateReceiver: BroadcastReceiver? = null

    fun checkIsBluetoothDeviceConnected(): Boolean {
        val hasPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || appContext.checkGrantedPermission(Manifest.permission.BLUETOOTH_CONNECT)
        if (!hasPermission) {
            return false
        }

        val bluetoothAdapter = appContext.getSystemService<BluetoothManager>()?.adapter
        val hfpState = try {
            bluetoothAdapter?.getProfileConnectionState(BluetoothHeadset.HEADSET)
        } catch (e: Exception) {
            logger.error("Failed to query HFP profile state", e)
            null
        }

        return bluetoothAdapter?.isEnabled == true && hfpState == BluetoothAdapter.STATE_CONNECTED
    }

    fun isBluetoothScoOn(): Boolean = try {
        audioManager.isBluetoothScoOn()
    } catch (e: Exception) {
        logger.error("Failed to determine current bluetooth sco state", e)
        false
    }

    fun startBluetoothScoConnection() {
        logger.info("Starting bluetooth sco connection")
        try {
            audioManager.startBluetoothSco()
        } catch (e: Exception) {
            logger.error("Failed to start bluetooth sco connection", e)
        }
    }

    fun stopBluetoothScoConnection() {
        logger.info("Stopping bluetooth sco connection")
        try {
            audioManager.stopBluetoothSco()
        } catch (e: Exception) {
            logger.error("Failed to stop bluetooth sco connection", e)
        }
    }

    fun requestAudioFocus(onFocusLost: () -> Unit) {
        logger.debug("requestAudioFocus")
        focusLostCallback = onFocusLost
        audioManager.requestAudioFocus(
            focusListener,
            AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
        )
    }

    fun abandonAudioFocus() {
        logger.debug("abandonAudioFocus")
        audioManager.abandonAudioFocus(focusListener)
        focusLostCallback = null
    }

    fun observeScoState(onStateChange: (Int) -> Unit) {
        if (scoStateReceiver != null) {
            logger.info("SCO observer already registered, skipping")
            return
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                logger.info("SCO broadcast received: {}", intent.action)
                onStateChange(
                    intent.getIntExtra(
                        /* name = */
                        AudioManager.EXTRA_SCO_AUDIO_STATE,
                        /* defaultValue = */
                        AudioManager.SCO_AUDIO_STATE_ERROR,
                    ),
                )
            }
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scoStateReceiver = receiver
        logger.info("SCO observer registered")
    }

    fun stopObservingScoState() {
        scoStateReceiver?.let { receiver ->
            runCatching { appContext.unregisterReceiver(receiver) }
            scoStateReceiver = null
        }
    }

    fun observeBluetoothState(onChange: (Boolean) -> Unit) {
        if (bluetoothStateReceiver != null) {
            logger.info("BT observer already registered, skipping")
            return
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                logger.info("BT broadcast received: {}", intent.action)
                onChange(checkIsBluetoothDeviceConnected())
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_FOUND)
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
        bluetoothStateReceiver = receiver
        logger.info("BT observer registered")
    }

    fun stopObservingBluetoothState() {
        bluetoothStateReceiver?.let {
            runCatching { appContext.unregisterReceiver(it) }
            bluetoothStateReceiver = null
        }
    }
}
