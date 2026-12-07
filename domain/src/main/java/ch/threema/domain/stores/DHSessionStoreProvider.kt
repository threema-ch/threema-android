package ch.threema.domain.stores

interface DHSessionStoreProvider {
    /**
     * Returns the [DHSessionStore], or throws an [IllegalStateException] if it is not currently open (due to the master key being locked)
     */
    val dhSessionStore: DHSessionStore
}
