package ch.threema.app

/**
 * Annotation to mark tests that may cause data loss in the Threema database,
 * file system or settings (e.g. when deleting the identity to test certain aspects of the app).
 */
@Target(
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY_GETTER,
    AnnotationTarget.PROPERTY_SETTER,
    AnnotationTarget.CLASS,
)
@Retention(AnnotationRetention.RUNTIME)
annotation class DangerousTest(val reason: String = "")
