package ch.threema.app.messagereceiver

import ch.threema.app.utils.ContactUtil

fun MessageReceiver<*>.isGatewayChat(): Boolean =
    this is ContactMessageReceiver && ContactUtil.isGatewayContact(contact.identity)
