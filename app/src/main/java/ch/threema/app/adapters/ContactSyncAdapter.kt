package ch.threema.app.adapters

import android.accounts.Account
import android.annotation.SuppressLint
import android.content.AbstractThreadedSyncAdapter
import android.content.ContentProviderClient
import android.content.Context
import android.content.SyncResult
import android.os.Bundle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import ch.threema.app.androidcontactsync.ContactSyncService
import ch.threema.app.androidcontactsync.types.ContactSyncResult
import ch.threema.app.utils.IntentDataUtil
import ch.threema.base.utils.getThreemaLogger
import kotlinx.coroutines.runBlocking
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("ContactSyncAdapter")

class ContactSyncAdapter(context: Context, autoInitialize: Boolean) : AbstractThreadedSyncAdapter(context, autoInitialize), KoinComponent {

    private val contactSyncService: ContactSyncService by inject()

    @SuppressLint("MissingPermission")
    override fun onPerformSync(
        account: Account?,
        extras: Bundle?,
        authority: String?,
        provider: ContentProviderClient?,
        syncResult: SyncResult,
    ) {
        logger.info("onPerformSync")

        try {
            // As we are running on a background thread, this is ok.
            val result = runBlocking {
                contactSyncService.sync()
            }
            when (result) {
                ContactSyncResult.SUCCESSFULLY_SYNCED -> {
                    // Hack to not schedule the next sync!
                    syncResult.stats.numUpdates = 0
                    syncResult.stats.numInserts = 0
                    syncResult.stats.numDeletes = 0
                    syncResult.stats.numEntries = 0

                    // Send a broadcast to let others know that the list has changed
                    LocalBroadcastManager.getInstance(context)
                        .sendBroadcast(IntentDataUtil.createActionIntentContactsChanged())
                }
                ContactSyncResult.SUPPRESSED -> {
                    logger.info("Contact sync is suppressed, retry later.")
                    // Workaround to trigger a soft error to retry the sync at a later moment
                    // See
                    //  - https://developer.android.com/reference/android/content/SyncResult#hasSoftError()
                    //  - https://developer.android.com/reference/android/content/SyncResult#SyncResult()
                    syncResult.stats.numIoExceptions++
                }
                ContactSyncResult.SKIPPED,
                ContactSyncResult.FAILED,
                ContactSyncResult.PRECONDITION_FAILED,
                ContactSyncResult.INTERRUPTED,
                -> Unit
            }
        } catch (_: InterruptedException) {
            logger.info("Sync was interrupted")
            return
        }
    }

    override fun onSyncCanceled() {
        logger.info("Sync has been cancelled")
        super.onSyncCanceled()
    }

    override fun onSyncCanceled(thread: Thread?) {
        logger.info("Sync has been cancelled on thread {}", thread)
        super.onSyncCanceled(thread)
    }
}
