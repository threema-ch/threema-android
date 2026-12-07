

package ch.threema.app.di

import androidx.annotation.AnyThread
import androidx.annotation.WorkerThread
import org.koin.core.scope.Scope

/**
 * Dependency-injectable classes may implement this interface. It allows them to react to the lifecycle of the master key.
 *
 * Must be used in conjunction with [sessionAware] and only by singletons.
 *
 * @see [LazilyCreatedSessionAware]
 * @see [EagerlyCreatedSessionAware]
 */
interface SessionAware {
    /**
     * This gets called *after* the master key becomes available for use but *before* the app is considered ready.
     *
     * It is guaranteed to be called on a background thread but in general, implementations of this method should complete quickly
     * to not slow down the starting up of the app.
     */
    suspend fun onSessionStarted() {}

    /**
     * This gets called *after* the master key is removed from memory, i.e., when the app is locked either through a passphrase or a remote secret.
     *
     * Implementers may use this to free up resources and clear sensitive data from memory, e.g., by clearing caches.
     */
    suspend fun onSessionEnded()
}

/**
 * Dependency-injectable classes may implement this interface. It allows them to react to the lifecycle of the master key.
 *
 * Must be used in conjunction with [sessionAware] and only by singletons.
 */
interface LazilyCreatedSessionAware : SessionAware {
    /**
     * This gets called if the master key is already available at the time the instance of the class implementing
     * [LazilyCreatedSessionAware] is created.
     *
     * This may be called on any thread, depending on where from the lazy instantiation of the implementing class was invoked. As such,
     * implementations of this must perform as little work as possible and should not block. If blocking is a concern, e.g. because data needs
     * to be loaded from IO, you should instead use [EagerlyCreatedSessionAware].
     */
    @AnyThread
    fun onCreatedDuringSession()

    override suspend fun onSessionEnded() {}
}

/**
 * Dependency-injectable classes may implement this interface. It allows them to react to the lifecycle of the master key.
 *
 * Must be used in conjunction with [sessionAware] and only by singletons, and requires that these singletons are created eagerly,
 * i.e., using `single(createdAtStart = true)`.
 */
interface EagerlyCreatedSessionAware : SessionAware {
    override suspend fun onSessionEnded() {}
}

interface JavaCompatSessionAware : SessionAware {
    @WorkerThread
    fun onSessionStartedJavaCompat() {}

    @WorkerThread
    fun onSessionEndedJavaCompat() {}

    override suspend fun onSessionStarted() {
        onSessionStartedJavaCompat()
    }

    override suspend fun onSessionEnded() {
        onSessionEndedJavaCompat()
    }
}

/**
 * Must be used inside Koin `single` definitions to register a component with the [SessionDependencyRegistry] when the [dependency] is created,
 * such that its implementation of the [SessionAware] callbacks get called when needed.
 */
@Suppress("UnusedReceiverParameter")
fun <T : SessionAware> Scope.sessionAware(dependency: T): T {
    SessionDependencyRegistry.register(dependency)
    return dependency
}
