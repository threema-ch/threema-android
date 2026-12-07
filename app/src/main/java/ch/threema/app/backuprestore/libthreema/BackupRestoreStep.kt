package ch.threema.app.backuprestore.libthreema

/**
 * Note: The order of entries is relevant for determining the overall progress.
 * The progress UI assumes that the steps will appear in this order.
 * It should match the order defined by libthreema.
 */
enum class BackupRestoreStep {
    USER_DATA,
    CONTACTS,
    DISTRIBUTION_LISTS,
    GROUPS,
    CSP_NONCES,
    D2D_NONCES,
    POLLS,
    MESSAGES,
}
