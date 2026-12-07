package ch.threema.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.getSystemService
import ch.threema.app.backuprestore.csv.BackupService
import ch.threema.app.receivers.ConnectivityChangeReceiver
import ch.threema.app.restrictions.AppRestrictionService
import ch.threema.app.services.LifetimeService
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.app.utils.ConfigUtils
import ch.threema.base.utils.getThreemaLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("GlobalBroadcastReceivers")

object GlobalBroadcastReceivers : KoinComponent {

    private val appStartupMonitor: AppStartupMonitor by inject()
    private val globalAppState: GlobalAppState by inject()
    private val appRestrictionService: AppRestrictionService by inject()
    private val lifetimeService: LifetimeService by inject()

    private val coroutineScope = CoroutineScope(Dispatchers.IO)

    @JvmStatic
    fun registerBroadcastReceivers(context: Context) {
        registerConnectivityChangeReceiver(context)
        registerDeviceIdleModeChangedReceiver(context)
        registerNotificationChannelGroupBlockStateChangedReceiver(context)
        registerAppRestrictionsChangeReceiver(context)
    }

    private fun registerConnectivityChangeReceiver(context: Context) {
        // This is called when a change in network connectivity has occurred.
        // Note: This is deprecated on API 28+!
        context.registerReceiver(
            ConnectivityChangeReceiver(),
            IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION),
        )
    }

    private fun registerDeviceIdleModeChangedReceiver(context: Context) {
        // This is called when the state of isDeviceIdleMode() changes.
        context.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val powerManager = context.getSystemService<PowerManager>() ?: return
                    if (powerManager.isDeviceIdleMode) {
                        logger.info("*** Device going to deep sleep")
                        coroutineScope.launch {
                            if (!appStartupMonitor.isReady()) {
                                return@launch
                            }
                            try {
                                lifetimeService.pause()
                            } catch (e: Exception) {
                                logger.error("Exception while pausing connection", e)
                            }

                            if (globalAppState.specialMode == GlobalAppState.SpecialMode.BACKUP_CREATE) {
                                context.stopService(Intent(context, BackupService::class.java))
                            }
                        }
                    } else {
                        logger.info("*** Device waking up")
                        coroutineScope.launch {
                            if (!appStartupMonitor.isReady()) {
                                return@launch
                            }
                            try {
                                lifetimeService.unpause()
                            } catch (e: Exception) {
                                logger.error("Exception while unpausing connection", e)
                            }
                        }
                    }
                }
            },
            IntentFilter(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED),
        )
    }

    private fun registerNotificationChannelGroupBlockStateChangedReceiver(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return
        }
        // This is called when a NotificationChannelGroup is blocked or unblocked.
        // This broadcast is only sent to the app that owns the channel group that has changed.
        context.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    try {
                        val blockedState = intent.getBooleanExtra(NotificationManager.EXTRA_BLOCKED_STATE, false)
                        val groupName = intent.getStringExtra(NotificationManager.EXTRA_NOTIFICATION_CHANNEL_GROUP_ID)
                        logger.info(
                            "*** Channel group {} blocked: {}",
                            groupName ?: "<not specified>",
                            blockedState,
                        )
                    } catch (e: Exception) {
                        logger.error("Could not get data from intent", e)
                    }
                }
            },
            IntentFilter(NotificationManager.ACTION_NOTIFICATION_CHANNEL_GROUP_BLOCK_STATE_CHANGED),
        )
    }

    private fun registerAppRestrictionsChangeReceiver(context: Context) {
        if (ConfigUtils.isWorkRestricted()) {
            context.registerReceiver(
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        logger.info("Restrictions have changed. Updating restrictions")
                        appRestrictionService.reload()
                    }
                },
                IntentFilter(Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED),
            )
        }
    }
}
