package ch.threema.app.stores

import ch.threema.app.di.EagerlyCreatedSessionAware
import ch.threema.app.eventbus.GlobalEventBuses
import ch.threema.app.eventbus.events.ProfileEvent
import ch.threema.base.ThreemaException
import ch.threema.base.crypto.KeyPair
import ch.threema.base.crypto.NaCl
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.common.takeUnlessEmpty
import ch.threema.domain.stores.IdentityStore
import ch.threema.domain.types.Identity
import ch.threema.domain.types.IdentityString
import ch.threema.libthreema.CryptoException
import java.util.Collections
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("IdentityStoreImpl")

class IdentityStoreImpl
@JvmOverloads
constructor(
    private val identityProvider: MutableIdentityProvider,
    private val preferenceStore: PreferenceStore,
    private val encryptedPreferenceStore: EncryptedPreferenceStore,
    private val globalEventBuses: GlobalEventBuses,
    private val dispatcherProvider: DispatcherProvider,
    private val derivePublicKey: (privateKey: ByteArray) -> ByteArray = NaCl.Companion::derivePublicKey,
) : IdentityStore, EagerlyCreatedSessionAware {

    private var identityData: IdentityData? = null
    private var publicNickname: String? = null

    private val naClCache: MutableMap<KeyPair, NaCl> = Collections.synchronizedMap(HashMap())

    override suspend fun onSessionStarted() {
        val identity = identityProvider.getIdentity()
        if (identity != null) {
            val serverGroup = preferenceStore.getString(PreferenceStore.PREFS_SERVER_GROUP)
                ?: error("No server group found")
            val publicKey = preferenceStore.getBytes(PreferenceStore.PREFS_PUBLIC_KEY)
                ?: error("No public key found")
            val privateKey = withContext(dispatcherProvider.io) {
                encryptedPreferenceStore.getBytes(EncryptedPreferenceStore.PREFS_PRIVATE_KEY)
            }
                ?.takeUnlessEmpty()
            val publicNickname = preferenceStore.getString(PreferenceStore.PREFS_PUBLIC_NICKNAME)

            if (privateKey == null) {
                logger.warn("Private key missing")
            }

            identityData = IdentityData(
                identity = identity,
                serverGroup = serverGroup,
                publicKey = publicKey,
                privateKey = privateKey,
            )
            this.publicNickname = publicNickname
        }
    }

    override suspend fun onSessionEnded() {
        identityData = null
        publicNickname = null
        naClCache.clear()
    }

    override fun encryptData(plaintext: ByteArray, nonce: ByteArray, receiverPublicKey: ByteArray) =
        identityData?.privateKey?.let { privateKey ->
            try {
                getCachedNaCl(privateKey, receiverPublicKey).encrypt(plaintext, nonce)
            } catch (cryptoException: CryptoException) {
                logger.error("Failed to encrypt data", cryptoException)
                null
            }
        }

    override fun decryptData(ciphertext: ByteArray, nonce: ByteArray, senderPublicKey: ByteArray) =
        identityData?.privateKey?.let { privateKey ->
            try {
                getCachedNaCl(privateKey, senderPublicKey).decrypt(ciphertext, nonce)
            } catch (cryptoException: CryptoException) {
                logger.error("Failed to decrypt data", cryptoException)
                null
            }
        }

    override fun calcSharedSecret(publicKey: ByteArray) =
        identityData?.privateKey?.let { privateKey ->
            try {
                getCachedNaCl(privateKey, publicKey).sharedSecret
            } catch (cryptoException: CryptoException) {
                logger.error("Failed to calculate shared secret", cryptoException)
                null
            }
        }

    override fun getIdentity() = identityData?.identity

    override fun getIdentityString() = getIdentity()?.value

    override fun getServerGroup() = identityData?.serverGroup

    override fun getPublicKey() = identityData?.publicKey

    override fun getPrivateKey() = identityData?.privateKey

    override fun getPublicNickname() = publicNickname.orEmpty()

    override fun setPublicNickname(publicNickname: String) {
        this.publicNickname = publicNickname
        preferenceStore.save(PreferenceStore.PREFS_PUBLIC_NICKNAME, publicNickname)
        globalEventBuses.profiles.emit(ProfileEvent.NicknameUpdated(publicNickname))
    }

    override fun storeIdentity(
        identity: IdentityString,
        serverGroup: String,
        privateKey: ByteArray,
    ) {
        val publicKey = try {
            derivePublicKey(privateKey)
        } catch (e: CryptoException) {
            throw ThreemaException("Could not derive public key", e)
        }
        identityData = IdentityData(
            identity = Identity(identity),
            serverGroup = serverGroup,
            publicKey = publicKey,
            privateKey = privateKey.takeUnless { it.isEmpty() },
        )

        identityProvider.setIdentity(Identity(identity))
        preferenceStore.save(PreferenceStore.PREFS_SERVER_GROUP, serverGroup)
        preferenceStore.save(PreferenceStore.PREFS_PUBLIC_KEY, publicKey)
        encryptedPreferenceStore.save(EncryptedPreferenceStore.PREFS_PRIVATE_KEY, privateKey)

        // default identity
        setPublicNickname(identity)
    }

    override fun clear() {
        identityData = null
        publicNickname = null

        identityProvider.setIdentity(null)
        preferenceStore.remove(
            setOf(
                PreferenceStore.PREFS_SERVER_GROUP,
                PreferenceStore.PREFS_PUBLIC_KEY,
            ),
        )
        encryptedPreferenceStore.remove(EncryptedPreferenceStore.PREFS_PRIVATE_KEY)
    }

    private fun getCachedNaCl(privateKey: ByteArray, publicKey: ByteArray): NaCl {
        // Check for cached NaCl instance to save heavy Curve25519 computation
        val hashKey = KeyPair(privateKey = privateKey, publicKey = publicKey)
        return naClCache.computeIfAbsent(hashKey) {
            NaCl(privateKey, publicKey)
        }
    }

    private data class IdentityData(
        val identity: Identity,
        val serverGroup: String,
        val publicKey: ByteArray,
        val privateKey: ByteArray?,
    ) {
        init {
            require(publicKey.size == NaCl.PUBLIC_KEY_BYTES)
            require(privateKey == null || privateKey.size == NaCl.SECRET_KEY_BYTES)
        }
    }
}
