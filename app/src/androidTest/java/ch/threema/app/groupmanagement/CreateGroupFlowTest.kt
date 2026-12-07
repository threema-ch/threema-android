package ch.threema.app.groupmanagement

import ch.threema.app.DangerousTest
import ch.threema.app.TestMultiDevicePropertyProvider
import ch.threema.app.groupflows.GroupCreateProperties
import ch.threema.app.groupflows.GroupFlowResult
import ch.threema.app.multidevice.MultiDeviceManager
import ch.threema.app.restrictions.AppRestrictions
import ch.threema.app.tasks.GroupCreateTask
import ch.threema.app.tasks.ReflectGroupSyncCreateTask
import ch.threema.app.testutils.TestHelpers
import ch.threema.app.testutils.TestHelpers.TestContact
import ch.threema.app.testutils.clearDatabaseAndCaches
import ch.threema.common.minus
import ch.threema.data.datatypes.AvailabilityStatus
import ch.threema.data.datatypes.ContactCreateReason
import ch.threema.data.datatypes.ConversationCategory
import ch.threema.data.datatypes.ConversationVisibility
import ch.threema.data.models.ContactModelData
import ch.threema.data.models.GroupModel
import ch.threema.data.models.GroupModelData
import ch.threema.domain.helpers.ControlledTaskManager
import ch.threema.domain.models.AcquaintanceLevel
import ch.threema.domain.models.ContactSyncState
import ch.threema.domain.models.IdentityState
import ch.threema.domain.models.IdentityType
import ch.threema.domain.models.ReadReceiptPolicy
import ch.threema.domain.models.TypingIndicatorPolicy
import ch.threema.domain.models.UserState
import ch.threema.domain.models.VerificationLevel
import ch.threema.domain.models.WorkVerificationLevel
import ch.threema.domain.protocol.connection.d2m.socket.D2mSocketCloseListener
import ch.threema.domain.taskmanager.Task
import ch.threema.domain.taskmanager.TaskCodec
import ch.threema.domain.taskmanager.TaskManager
import ch.threema.test.TestData.PUBLIC_KEY
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * This test asserts that the corresponding tasks have been scheduled when running the 'create group' flow.
 */
@DangerousTest
class CreateGroupFlowTest : GroupFlowTest(), KoinComponent {
    private val appRestrictions: AppRestrictions by inject()

    private val myContact: TestContact = TestHelpers.TEST_CONTACT

    private val initialContactModelData = ContactModelData(
        identity = "12345678",
        publicKey = PUBLIC_KEY,
        createdAt = Instant.now(),
        lastUpdateAt = null,
        firstName = "",
        lastName = "",
        verificationLevel = VerificationLevel.SERVER_VERIFIED,
        workVerificationLevel = WorkVerificationLevel.NONE,
        nickname = null,
        identityType = IdentityType.REGULAR,
        acquaintanceLevel = AcquaintanceLevel.DIRECT,
        activityState = IdentityState.ACTIVE,
        syncState = ContactSyncState.INITIAL,
        featureMask = 255u,
        readReceiptPolicy = ReadReceiptPolicy.DEFAULT,
        typingIndicatorPolicy = TypingIndicatorPolicy.DEFAULT,
        conversationVisibility = ConversationVisibility.NORMAL,
        conversationCategory = ConversationCategory.DEFAULT,
        profilePictureBlobId = null,
        androidContactLookupInfo = null,
        localProfilePictureExpires = null,
        isRestored = false,
        jobTitle = null,
        department = null,
        notificationTriggerPolicyOverride = null,
        availabilityStatus = AvailabilityStatus.None,
        workLastFullSyncAt = null,
    )

    private lateinit var controlledTaskManager: ControlledTaskManager
    private lateinit var multiDeviceManagerMock: MultiDeviceManager

    override fun getInstrumentationTestModule(): Module = module {
        factory<TaskManager> { controlledTaskManager }
        factory<MultiDeviceManager> { multiDeviceManagerMock }
    }

    @BeforeTest
    fun setup() {
        multiDeviceManagerMock = mockk {
            every { isMultiDeviceActive } returns false
            every { isMdDisabledOrSupportsFs } returns true
            every { propertiesProvider } returns TestMultiDevicePropertyProvider
            every { socketCloseListener } returns D2mSocketCloseListener { }
        }
        controlledTaskManager = ControlledTaskManager()

        clearDatabaseAndCaches()

        assert(myContact.identity == TestHelpers.ensureIdentity(serviceManager))

        serviceManager.modelRepositories.contacts.persistNewContact(initialContactModelData, ContactCreateReason.USER)
    }

    @Test
    fun testKnownMemberMD() = runTest {
        val memberIdentity = initialContactModelData.identity

        // Assert that the member exists as a contact
        assertNotNull(contactModelRepository.getByIdentity(memberIdentity))

        testAndAssertSuccessfulGroupCreation(
            GroupCreateProperties(
                name = "Test",
                profilePicture = null,
                members = setOf(memberIdentity),
            ),
            ReflectionExpectation.REFLECTION_SUCCESS,
        )
    }

    @Test
    fun testKnownMemberNonMD() = runTest {
        val memberIdentity = initialContactModelData.identity

        // Assert that the member exists as a contact
        assertNotNull(contactModelRepository.getByIdentity(memberIdentity))

        testAndAssertSuccessfulGroupCreation(
            GroupCreateProperties(
                name = "Test",
                profilePicture = null,
                members = setOf(memberIdentity),
            ),
            ReflectionExpectation.REFLECTION_SKIPPED,
        )
    }

    @Test
    fun testNotesGroupMD() = runTest {
        testAndAssertSuccessfulGroupCreation(
            GroupCreateProperties(
                name = "Test",
                profilePicture = null,
                members = emptySet(),
            ),
            ReflectionExpectation.REFLECTION_SUCCESS,
        )
    }

    @Test
    fun testNotesGroupNonMD() = runTest {
        testAndAssertSuccessfulGroupCreation(
            GroupCreateProperties(
                name = "Test",
                profilePicture = null,
                members = emptySet(),
            ),
            ReflectionExpectation.REFLECTION_SKIPPED,
        )
    }

    @Test
    fun testUnknownMemberMD() = runTest {
        val unknownIdentity = "0UNKNOWN"

        // Assert that the identity is really unknown
        assertNull(contactModelRepository.getByIdentity(unknownIdentity))

        val groupFlowResult: GroupFlowResult = testGroupCreation(
            GroupCreateProperties(
                name = "Test",
                profilePicture = null,
                members = setOf(initialContactModelData.identity, unknownIdentity),
            ),
            ReflectionExpectation.REFLECTION_FAIL,
        )

        assertIs<GroupFlowResult.Failure.Other>(groupFlowResult)
    }

    @Test
    fun shouldNotCreateGroupWhenMdActiveButConnectionIsLost() = runTest {
        // arrange
        val groupFlowDispatcher = getGroupFlowDispatcher(
            setupConfig = SetupConfig.MULTI_DEVICE_ENABLED,
            taskManager = controlledTaskManager,
            connection = ConnectionDisconnected,
        )

        // act
        val groupFlowResult: GroupFlowResult = groupFlowDispatcher.runCreateGroupFlow(
            appRestrictions,
            GroupCreateProperties(
                name = "Test",
                profilePicture = null,
                members = setOf(initialContactModelData.identity),
            ),
        ).await()

        // assert
        assertIs<GroupFlowResult.Failure.Network>(groupFlowResult)
    }

    private suspend fun testAndAssertSuccessfulGroupCreation(
        groupCreateProperties: GroupCreateProperties,
        reflectionExpectation: ReflectionExpectation,
    ): GroupModel {
        val createGroupFlowResult = testGroupCreation(groupCreateProperties, reflectionExpectation)
        assertIs<GroupFlowResult.Success>(createGroupFlowResult)
        val groupModel = createGroupFlowResult.groupModel
        groupModel.assertCreatedFrom(groupCreateProperties)
        groupModel.assertNewGroup()
        return groupModel
    }

    private suspend fun testGroupCreation(
        groupCreateProperties: GroupCreateProperties,
        reflectionExpectation: ReflectionExpectation,
    ): GroupFlowResult {
        val scheduledTaskAssertions: MutableList<(Task<*, TaskCodec>) -> Unit> = mutableListOf()

        // If multi device is enabled, then we expect the ReflectGroupSyncCreateTask to be scheduled
        if (reflectionExpectation.setupConfig == SetupConfig.MULTI_DEVICE_ENABLED) {
            scheduledTaskAssertions.add { task ->
                assertIs<ReflectGroupSyncCreateTask>(task)
            }
        }

        // If the group is not a notes group, we expect that a task is scheduled that sends out csp
        // messages.
        val isNotesGroup = groupCreateProperties.members.isEmpty()
        val reflectionFails = reflectionExpectation == ReflectionExpectation.REFLECTION_FAIL
        if (!isNotesGroup && !reflectionFails) {
            scheduledTaskAssertions.add { task ->
                assertIs<GroupCreateTask>(task)
            }
        }

        // Prepare task manager and group flow dispatcher
        controlledTaskManager.setScheduledTaskAssertions(scheduledTaskAssertions)
        if (reflectionExpectation.setupConfig == SetupConfig.MULTI_DEVICE_ENABLED) {
            every { multiDeviceManagerMock.isMdDisabledOrSupportsFs } returns false
            every { multiDeviceManagerMock.isMultiDeviceActive } returns true
        } else {
            every { multiDeviceManagerMock.isMdDisabledOrSupportsFs } returns true
            every { multiDeviceManagerMock.isMultiDeviceActive } returns false
        }
        val groupFlowDispatcher = getGroupFlowDispatcher(
            reflectionExpectation.setupConfig,
            controlledTaskManager,
            ConnectionLoggedIn,
        )

        // Run create group flow
        val groupFlowResult: GroupFlowResult = groupFlowDispatcher.runCreateGroupFlow(
            appRestrictions,
            groupCreateProperties,
        ).await()

        // Assert that all expected tasks have been scheduled
        assert(controlledTaskManager.pendingTaskAssertions.isEmpty()) {
            "There are ${controlledTaskManager.pendingTaskAssertions.size} pending task assertions left"
        }

        return groupFlowResult
    }

    private fun GroupModel?.assertCreatedFrom(groupCreateProperties: GroupCreateProperties) {
        assertNotNull(this)
        data.assertCreatedFrom(groupCreateProperties)
    }

    private fun GroupModelData?.assertCreatedFrom(groupCreateProperties: GroupCreateProperties) {
        assertNotNull(this)
        assertEquals(groupCreateProperties.name, name)
        assertEquals(groupCreateProperties.members, otherMembers)
    }

    private fun GroupModel?.assertNewGroup() {
        assertNotNull(this)
        data.assertNewGroup()
    }

    private fun GroupModelData?.assertNewGroup() {
        assertNotNull(this)
        assertEquals(UserState.MEMBER, userState)
        assertEquals(lastUpdate, createdAt)
        assertTrue {
            val now = Instant.now()
            createdAt in (now - 30.seconds)..<now
        }
        assertEquals(ConversationVisibility.NORMAL, conversationVisibility)
        assertNull(groupDescription)
        assertNull(groupDescriptionChangedAt)
    }
}
