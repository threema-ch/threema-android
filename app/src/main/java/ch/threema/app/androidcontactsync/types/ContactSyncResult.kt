package ch.threema.app.androidcontactsync.types

enum class ContactSyncResult {
    SUCCESSFULLY_SYNCED,
    SUPPRESSED,
    SKIPPED,
    FAILED,
    PRECONDITION_FAILED,
    INTERRUPTED,
}
