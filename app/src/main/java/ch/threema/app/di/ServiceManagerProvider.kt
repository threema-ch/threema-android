package ch.threema.app.di

import ch.threema.app.managers.ServiceManager

@Deprecated("Use Koin instead")
interface ServiceManagerProvider {
    @Deprecated("Use Koin instead")
    fun get(): ServiceManager?

    @Deprecated("Use Koin instead")
    fun require(): ServiceManager
}
