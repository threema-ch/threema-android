package ch.threema.app.di

import ch.threema.app.managers.ServiceManager

@Deprecated("Use Koin instead")
class ServiceManagerProviderImpl : ServiceManagerProvider {
    @Volatile
    private var serviceManager: ServiceManager? = null

    fun onSessionStarted() {
        serviceManager = ServiceManager()
    }

    fun onSessionEnded() {
        serviceManager = null
    }

    @Deprecated("Use Koin instead")
    override fun get() =
        serviceManager

    @Deprecated("Use Koin instead")
    override fun require(): ServiceManager =
        serviceManager ?: throw AppNotReadyException()
}
