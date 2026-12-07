package ch.threema.app.androidcontactsync

import ch.threema.data.models.ContactModel
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.models.AcquaintanceLevel
import ch.threema.domain.models.IdentityState
import ch.threema.domain.models.WorkVerificationLevel
import ch.threema.domain.types.Identity
import ch.threema.testhelpers.testDispatcherProvider
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import testdata.TestData
import testdata.TestData.Identities

class DuplicateContactNameDetectionStepsTest {

    private companion object {
        val OTHER_6 = Identity("66666666")
    }

    private lateinit var contactModelRepositoryMock: ContactModelRepository

    private fun TestScope.createSteps() =
        DuplicateContactNameDetectionSteps(
            contactModelRepository = contactModelRepositoryMock,
            dispatcherProvider = testDispatcherProvider(),
        )

    @Before
    fun before() {
        contactModelRepositoryMock = mockk()
    }

    private fun stubContacts(vararg contactModels: ContactModel) {
        every { contactModelRepositoryMock.getAll() } returns contactModels.toList()
    }

    private fun createContact(
        identity: Identity = Identities.OTHER_1,
        firstName: String = "Erika",
        lastName: String = "Muster",
        activityState: IdentityState = IdentityState.ACTIVE,
    ): ContactModel = TestData.createContactModel(
        identity = identity,
        firstname = firstName,
        lastname = lastName,
        activityState = activityState,
    )

    private fun createContact(
        identity: Identity = Identities.OTHER_1,
        firstName: String = "Erika",
        lastName: String = "Muster",
        acquaintanceLevel: AcquaintanceLevel,
        workVerificationLevel: WorkVerificationLevel = WorkVerificationLevel.NONE,
    ): ContactModel = mockk {
        every { data } returns TestData.createContactModelData(
            identity = identity,
            firstName = firstName,
            lastName = lastName,
            acquaintanceLevel = acquaintanceLevel,
            workVerificationLevel = workVerificationLevel,
        )
    }

    @Test
    fun `returns an empty set if there are no contacts`() = runTest {
        // arrange
        stubContacts()
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(emptySet(), result)
    }

    @Test
    fun `returns an empty set if no contacts share the same name`() = runTest {
        // arrange
        stubContacts(
            createContact(identity = Identities.OTHER_1, firstName = "Erika", lastName = "Muster"),
            createContact(identity = Identities.OTHER_2, firstName = "Max", lastName = "Muster"),
            createContact(identity = Identities.OTHER_3, firstName = "Maximilian", lastName = "Muster"),
        )
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(emptySet(), result)
    }

    @Test
    fun `returns the largest group of contacts with the same name`() = runTest {
        // arrange
        val erika1 = createContact(identity = Identities.OTHER_1, firstName = "Erika", lastName = "Muster")
        val erika2 = createContact(identity = Identities.OTHER_2, firstName = "Erika", lastName = "Muster")
        val max1 = createContact(identity = Identities.OTHER_3, firstName = "Max", lastName = "Muster")
        val max2 = createContact(identity = Identities.OTHER_4, firstName = "Max", lastName = "Muster")
        val max3 = createContact(identity = Identities.OTHER_5, firstName = "Max", lastName = "Muster")
        val maximilian = createContact(identity = OTHER_6, firstName = "Maximilian", lastName = "Muster")
        stubContacts(erika1, erika2, max1, max2, max3, maximilian)
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(setOf(max1, max2, max3), result)
    }

    @Test
    fun `returns one of the groups if multiple groups have the same largest size`() = runTest {
        // arrange
        stubContacts(
            createContact(identity = Identities.OTHER_1, firstName = "Erika", lastName = "Muster"),
            createContact(identity = Identities.OTHER_2, firstName = "Erika", lastName = "Muster"),
            createContact(identity = Identities.OTHER_3, firstName = "Max", lastName = "Muster"),
            createContact(identity = Identities.OTHER_4, firstName = "Max", lastName = "Muster"),
        )
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(2, result.size)
    }

    @Test
    fun `ignores contacts that are not active`() = runTest {
        // arrange
        stubContacts(
            createContact(identity = Identities.OTHER_1, activityState = IdentityState.INACTIVE),
            createContact(identity = Identities.OTHER_2, activityState = IdentityState.INACTIVE),
        )
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(emptySet(), result)
    }

    @Test
    fun `ignores contacts that are not direct`() = runTest {
        // arrange
        stubContacts(
            createContact(
                identity = Identities.OTHER_1,
                acquaintanceLevel = AcquaintanceLevel.GROUP_OR_DELETED,
            ),
            createContact(
                identity = Identities.OTHER_2,
                acquaintanceLevel = AcquaintanceLevel.GROUP_OR_DELETED,
            ),
        )
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(emptySet(), result)
    }

    @Test
    fun `ignores contacts that are work verified`() = runTest {
        // arrange
        stubContacts(
            createContact(
                identity = Identities.OTHER_1,
                acquaintanceLevel = AcquaintanceLevel.DIRECT,
                workVerificationLevel = WorkVerificationLevel.WORK_SUBSCRIPTION_VERIFIED,
            ),
            createContact(
                identity = Identities.OTHER_2,
                acquaintanceLevel = AcquaintanceLevel.DIRECT,
                workVerificationLevel = WorkVerificationLevel.WORK_SUBSCRIPTION_VERIFIED,
            ),
        )
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(emptySet(), result)
    }

    @Test
    fun `ignores contacts without a name`() = runTest {
        // arrange
        stubContacts(
            createContact(identity = Identities.OTHER_1, firstName = "", lastName = ""),
            createContact(identity = Identities.OTHER_2, firstName = "", lastName = ""),
            createContact(identity = Identities.OTHER_3, firstName = "", lastName = ""),
        )
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(emptySet(), result)
    }

    @Test
    fun `does not treat contacts with only a first name and only a last name as duplicates`() = runTest {
        // arrange
        stubContacts(
            createContact(identity = Identities.OTHER_1, firstName = "Erika", lastName = ""),
            createContact(identity = Identities.OTHER_2, firstName = "", lastName = "Muster"),
        )
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(emptySet(), result)
    }

    @Test
    fun `does not treat a concatenated first and last name as the same name`() = runTest {
        // arrange
        stubContacts(
            createContact(identity = Identities.OTHER_1, firstName = "ErikaMuster", lastName = ""),
            createContact(identity = Identities.OTHER_2, firstName = "Erika", lastName = "Muster"),
        )
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(emptySet(), result)
    }

    @Test
    fun `ignores contacts without data`() = runTest {
        // arrange
        val contactWithoutData = mockk<ContactModel> {
            every { data } returns null
        }
        val erika1 = createContact(identity = Identities.OTHER_1)
        val erika2 = createContact(identity = Identities.OTHER_2)
        stubContacts(contactWithoutData, erika1, erika2)
        val steps = createSteps()

        // act
        val result = steps.run()

        // assert
        assertEquals(setOf(erika1, erika2), result)
    }
}
