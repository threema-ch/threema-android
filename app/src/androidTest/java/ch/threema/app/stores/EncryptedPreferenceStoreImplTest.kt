package ch.threema.app.stores

import app.cash.turbine.test
import ch.threema.common.stateFlowOf
import ch.threema.localcrypto.MasterKey
import ch.threema.localcrypto.MasterKeyImpl
import ch.threema.localcrypto.MasterKeyProvider
import ch.threema.localcrypto.exceptions.MasterKeyLockedException
import ch.threema.testhelpers.createTempDirectory
import ch.threema.testhelpers.expectItem
import ch.threema.testhelpers.testDispatcherProvider
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class EncryptedPreferenceStoreImplTest {

    private lateinit var directory: File
    private var _store: EncryptedPreferenceStore? = null

    @BeforeTest
    fun setUp() {
        directory = createTempDirectory()
    }

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
        _store = null
    }

    private val TestScope.store: EncryptedPreferenceStore
        get() {
            _store?.let {
                return it
            }
            val store = EncryptedPreferenceStoreImpl(
                directory = directory,
                masterKeyProvider = MasterKeyProvider(
                    masterKeyFlow = stateFlowOf(MasterKeyImpl(MASTER_KEY_DATA)),
                ),
                dispatcherProvider = testDispatcherProvider(),
            )
            _store = store
            return store
        }

    @Test
    fun checkingForAndRemovingKeys() = runTest {
        assertFalse(store.containsKey("foo"))

        store.save("foo", "Hello Wörld")

        assertTrue(store.containsKey("foo"))

        store.remove("foo")

        assertFalse(store.containsKey("foo"))
    }

    @Test
    fun clearDeletesEverything() = runTest {
        assertFalse(store.containsKey("foo"))

        store.save("foo", "Hello Wörld")
        store.save("bar", arrayOf("a", "b", "c"))

        store.clear()

        assertFalse(store.containsKey("foo"))
        assertFalse(store.containsKey("bar"))
    }

    @Test
    fun saveAndGetString() = runTest {
        assertNull(store.getString("foo"))

        store.save("foo", "Hello Wörld")

        assertEquals("Hello Wörld", store.getString("foo"))
    }

    @Test
    fun saveAndGetNullString() = runTest {
        store.save("foo", "Hello Wörld")

        store.save("foo", null as String?)

        assertNull(store.getString("foo"))
    }

    @Test
    fun saveAndGetByteArray() = runTest {
        val bytes = byteArrayOf(1, 2, 3)

        store.save("foo", bytes)

        assertContentEquals(bytes, store.getBytes("foo"))
    }

    @Test
    fun saveAndGetStringArray() = runTest {
        val strings = arrayOf("Hello", "World")

        store.save("foo", strings)

        assertContentEquals(strings, store.getStringArray("foo"))
    }

    @Test
    fun saveAndGetEmptyStringArray() = runTest {
        val strings = arrayOf<String>()

        store.save("foo", strings)

        assertContentEquals(strings, store.getStringArray("foo"))
    }

    @Test
    fun saveAndGetMap() = runTest {
        val map = mapOf("a" to "Hello", "b" to "World", "c" to null)

        store.save("foo", map)

        assertEquals(map, store.getMap("foo"))
    }

    @Test
    fun saveAndGetInvalidMap() = runTest {
        store.save("foo", "not a map")

        assertNull(store.getMap("foo"))
    }

    @Test
    fun defaultValues() = runTest {
        assertNull(store.getString("foo"))
        assertNull(store.getStringArray("foo"))
        assertNull(store.getMap("foo"))
        assertNull(store.getBytes("foo"))
    }

    @Test
    fun getStringFromPreviouslyEncryptedFile() = runTest {
        File(directory, ".crs-test")
            .writeBytes(
                byteArrayOf(
                    -116, 41, -38, -100, 96, 67, -28, -11, -118, -59, -33, -25,
                    58, -51, 27, -9, -84, -102, -29, 97, 97, 101, -124, 32, 111,
                    57, -54, -68, 37, 100, 119, 42,
                ),
            )

        assertEquals("Hello", store.getString("test"))
    }

    @Test
    fun storingNewValueReplacesThePrevious() = runTest {
        store.save("foo", "Hello Wörld! This is a long string, much longer than the second one.")
        store.save("foo", "Hi")

        assertEquals("Hi", store.getString("foo"))
    }

    @Test
    fun stringArrayValuesCannotContainSemicolon() = runTest {
        assertFailsWith<IllegalArgumentException> {
            store.save("foo", arrayOf("Hi", "Hello;World"))
        }
    }

    @Test
    fun readFailsWhenMasterKeyIsLocked() = runTest {
        val masterKeyFlow = MutableStateFlow<MasterKey?>(MasterKeyImpl(MASTER_KEY_DATA))
        val store = EncryptedPreferenceStoreImpl(
            directory = directory,
            masterKeyProvider = MasterKeyProvider(
                masterKeyFlow = masterKeyFlow,
            ),
            dispatcherProvider = testDispatcherProvider(),
        )
        store.clear()
        store.save("foo", "Test")

        masterKeyFlow.value = null

        assertFailsWith<MasterKeyLockedException> {
            store.getString("foo")
        }
    }

    @Test
    fun saveFailsWhenMasterKeyIsLocked() = runTest {
        val store = EncryptedPreferenceStoreImpl(
            directory = directory,
            masterKeyProvider = MasterKeyProvider(
                masterKeyFlow = stateFlowOf(null),
            ),
            dispatcherProvider = testDispatcherProvider(),
        )
        store.clear()

        assertFailsWith<MasterKeyLockedException> {
            store.save("foo", "Hello")
        }
    }

    @Test
    fun watchString() = runTest {
        val masterKeyFlow = MutableStateFlow<MasterKey?>(MasterKeyImpl(MASTER_KEY_DATA))
        val store = EncryptedPreferenceStoreImpl(
            directory = directory,
            masterKeyProvider = MasterKeyProvider(
                masterKeyFlow = masterKeyFlow,
            ),
            dispatcherProvider = testDispatcherProvider(),
        )

        backgroundScope.launch {
            advanceUntilIdle()

            store.save("foo", "Test1")
            advanceUntilIdle()

            store.save("foo", "Test2")
            advanceUntilIdle()

            store.remove("foo")
            advanceUntilIdle()

            // Making an unrelated change should not emit anything
            store.save("bar", "Test3")
            advanceUntilIdle()

            store.save("foo", "Test4")
            advanceUntilIdle()

            store.clear()
            advanceUntilIdle()

            store.save("foo", "Test5")
            advanceUntilIdle()

            // Locking the master key should not emit anything
            masterKeyFlow.value = null
            advanceUntilIdle()

            // Values are emitted normally again once the master key is unlocked again
            masterKeyFlow.value = MasterKeyImpl(MASTER_KEY_DATA)
            store.save("foo", "Test6")
        }

        store.watchString("foo").test {
            expectItem(null)
            expectItem("Test1")
            expectItem("Test2")
            expectItem(null)
            expectItem("Test4")
            expectItem(null)
            expectItem("Test5")
            expectItem("Test6")
        }
    }

    companion object {
        private val MASTER_KEY_DATA = ByteArray(32) { it.toByte() }
    }
}
