package ch.threema.app.services

import android.app.Service
import android.content.Intent
import android.os.IBinder
import ch.threema.app.adapters.ContactSyncAdapter

class ContactSyncAdapterService : Service() {
    private val contactSyncAdapter by lazy {
        ContactSyncAdapter(applicationContext, true)
    }

    override fun onBind(intent: Intent?): IBinder? =
        contactSyncAdapter.syncAdapterBinder
}
