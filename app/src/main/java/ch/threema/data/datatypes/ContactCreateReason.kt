package ch.threema.data.datatypes

/**
 * The reason why a contact was created. This is used to log how a contact was created.
 */
enum class ContactCreateReason {
    /**
     * The contact was created by the user, e.g. via the UI.
     */
    USER,

    /**
     * The contact was created as part of processing an incoming message.
     */
    INCOMING_MESSAGE,

    /**
     * The contact was created as part of processing an incoming group setup message.
     */
    INCOMING_GROUP_SETUP,

    /**
     * The contact was created from a d2d contact sync message received from another device.
     */
    D2D_SYNC,

    /**
     * The contact was created via the Android contact synchronization.
     */
    ANDROID_CONTACT_SYNC,

    /**
     * The contact was created by adding a work contact from the work directory.
     */
    WORK_DIRECTORY,

    /**
     * The contact was created during a work sync.
     */
    WORK_SYNC,

    /**
     * The contact was restored from a Threema Safe backup.
     */
    THREEMA_SAFE,

    /**
     * The contact was restored from a data backup.
     */
    BACKUP_RESTORE,

    /**
     * The contact was created via libthreema.
     */
    LIBTHREEMA,

    /**
     * The contact was created as part of a P2P call handshake.
     */
    P2P_CALL_HANDSHAKE,
}
