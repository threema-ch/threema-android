package ch.threema.app

import ch.threema.app.multidevice.MultiDeviceManager
import ch.threema.app.services.DefaultServerAddressProvider
import ch.threema.app.services.LifetimeService
import ch.threema.domain.protocol.ServerAddressProvider
import ch.threema.domain.taskmanager.TaskManager
import io.mockk.every
import io.mockk.mockk
import org.koin.dsl.module

@JvmField
val deviceTestModule = module {
    factory<ServerAddressProvider> {
        DefaultServerAddressProvider(
            preferenceService = mockk {
                every { isIpv6Preferred() } returns false
            },
        )
    }
    factory<LifetimeService> {
        mockk<LifetimeService>(relaxed = true) {
            every { isActive } returns true
        }
    }
    factory<MultiDeviceManager> {
        mockk<MultiDeviceManager> {
            every { isMultiDeviceActive } returns false
            every { isMdDisabledOrSupportsFs } returns true
        }
    }
    factory<TaskManager> {
        mockk<TaskManager>(relaxed = true)
    }
}
