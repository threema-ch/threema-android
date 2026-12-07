package ch.threema.app.services.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ch.threema.android.buildBroadcastReceiverIntent
import ch.threema.android.goAsync
import ch.threema.app.startup.awaitAppReady
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class NotificationDismissedBroadcastReceiver : BroadcastReceiver(), KoinComponent {

    private val notificationService: NotificationService by inject()

    override fun onReceive(context: Context, intent: Intent) = goAsync {
        awaitAppReady()
        notificationService.onConversationNotificationDismissed()
    }

    companion object {
        fun createIntent(context: Context) = buildBroadcastReceiverIntent<NotificationDismissedBroadcastReceiver>(context)
    }
}
