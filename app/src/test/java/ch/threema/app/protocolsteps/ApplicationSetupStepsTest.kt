package ch.threema.app.protocolsteps

import ch.threema.app.work.LegacyWorkPropertiesUpdater
import ch.threema.app.workers.ContactUpdateWorker
import ch.threema.testhelpers.testDispatcherProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ApplicationSetupStepsTest {

    @BeforeTest
    fun setUp() {
        mockkObject(ContactUpdateWorker)
        every { ContactUpdateWorker.sendFeatureMaskAndUpdateContacts(any(), any(), any(), any(), any()) } returns true
    }

    @AfterTest
    fun tearDown() {
        unmockkObject(ContactUpdateWorker)
    }

    @Test
    fun `setup steps calls legacy work endpoint`() = runTest {
        val legacyWorkPropertiesUpdaterMock = mockk<LegacyWorkPropertiesUpdater> {
            coEvery { run() } returns LegacyWorkPropertiesUpdater.UpdateLegacyWorkPropertiesResult.Success
        }
        val applicationSetupSteps = ApplicationSetupSteps(
            contactModelRepository = mockk(relaxed = true),
            groupModelRepository = mockk(relaxed = true),
            groupService = mockk(relaxed = true),
            legacyWorkPropertiesUpdater = legacyWorkPropertiesUpdaterMock,
            apiConnector = mockk(relaxed = true),
            userService = mockk(relaxed = true),
            preferenceService = mockk(relaxed = true),
            groupFlowDispatcher = mockk(relaxed = true),
            multiDeviceManager = mockk(relaxed = true),
            taskManager = mockk(relaxed = true),
            updateUserAvailabilityStatusUseCase = mockk(relaxed = true),
            dispatcherProvider = testDispatcherProvider(),
        )

        val success = applicationSetupSteps.run()

        assertTrue(success)
        coVerify(exactly = 1) { legacyWorkPropertiesUpdaterMock.run() }
    }
}
