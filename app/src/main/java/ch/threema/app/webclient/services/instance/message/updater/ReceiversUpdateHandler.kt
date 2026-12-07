package ch.threema.app.webclient.services.instance.message.updater

import ch.threema.app.androidcontactsync.ContactSyncService
import ch.threema.app.androidcontactsync.types.ContactSyncState
import ch.threema.app.managers.ListenerManager
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.ContactService
import ch.threema.app.utils.executor.HandlerExecutor
import ch.threema.app.webclient.Protocol
import ch.threema.app.webclient.converter.Contact
import ch.threema.app.webclient.converter.MsgpackObjectBuilder
import ch.threema.app.webclient.converter.Receiver
import ch.threema.app.webclient.exceptions.ConversionException
import ch.threema.app.webclient.services.instance.MessageDispatcher
import ch.threema.app.webclient.services.instance.MessageUpdater
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.data.datatypes.ContactNameFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("ReceiversUpdateHandler")

/**
 * Listen for changes that require the entire list of contacts to be refreshed in Threema Web.
 *
 * Example: When the name format of the contacts changes.
 */
class ReceiversUpdateHandler(
    private val handler: HandlerExecutor,
    private val updateDispatcher: MessageDispatcher,
    private val contactService: ContactService,
    private val preferenceService: PreferenceService,
) : MessageUpdater(Protocol.SUB_TYPE_RECEIVERS), KoinComponent {

    private val contactSettingsListener = object : ch.threema.app.listeners.ContactSettingsListener {
        override fun onSortingChanged() {
            logger.debug("ContactSettingsListener: onSortingChanged")
            handler.post { this@ReceiversUpdateHandler.updateContacts() }
        }

        override fun onNameFormatChanged(nameFormat: ContactNameFormat) {
            logger.debug("ContactSettingsListener: onNameFormatChanged")
            handler.post { this@ReceiversUpdateHandler.updateContacts() }
        }

        override fun onInactiveContactsSettingChanged() {
            logger.debug("ContactSettingsListener: onInactiveContactsSettingChanged")
            handler.post { this@ReceiversUpdateHandler.updateContacts() }
        }
    }

    private val contactSyncService: ContactSyncService by inject()
    private val dispatcherProvider: DispatcherProvider by inject()

    private var coroutineScope: CoroutineScope? = null

    override fun register() {
        ListenerManager.contactSettingsListeners.add(contactSettingsListener)

        coroutineScope?.cancel()
        coroutineScope = CoroutineScope(dispatcherProvider.worker)
        coroutineScope?.launch {
            contactSyncService.watchSyncState()
                .dropWhile { syncState ->
                    when (syncState) {
                        ContactSyncState.IDLE -> true
                        ContactSyncState.SYNCING -> false
                    }
                }
                .filter { syncState ->
                    when (syncState) {
                        ContactSyncState.IDLE -> true
                        ContactSyncState.SYNCING -> false
                    }
                }
                .collect {
                    this@ReceiversUpdateHandler.updateContacts()
                }
        }
    }

    override fun unregister() {
        logger.debug("unregister()")
        ListenerManager.contactSettingsListeners.remove(contactSettingsListener)
        coroutineScope?.cancel()
        coroutineScope = null
    }

    private fun updateContacts() {
        try {
            val args = MsgpackObjectBuilder()
                .put(Protocol.ARGUMENT_RECEIVER_TYPE, Receiver.Type.CONTACT)

            val data = Contact.convert(
                contactService.find(Contact.getContactFilter()),
                preferenceService.getContactNameFormat(),
            )

            logger.debug("Sending receivers update")
            this.send(this.updateDispatcher, data, args)
        } catch (e: ConversionException) {
            logger.error("Exception", e)
        }
    }
}
