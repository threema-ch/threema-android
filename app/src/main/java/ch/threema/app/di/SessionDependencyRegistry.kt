package ch.threema.app.di

import androidx.annotation.AnyThread
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps track of singletons that need to be informed about master key lifecycle events.
 *
 * @see [SessionAware]
 * @see [sessionAware]
 */
object SessionDependencyRegistry {
    @Volatile
    private var isInSession = false
    private val registry = mutableSetOf<SessionAware>()

    private val mutex = Mutex()

    @AnyThread
    fun register(dependency: SessionAware) {
        try {
            runBlocking {
                mutex.lock()
            }
            require(registry.add(dependency)) { "Duplicate dependency: $dependency" }
            if (isInSession && dependency is LazilyCreatedSessionAware) {
                dependency.onCreatedDuringSession()
            }
        } finally {
            mutex.unlock()
        }
    }

    suspend fun onSessionStarted() = mutex.withLock {
        if (!isInSession) {
            supervisorScope {
                registry.map { dependency ->
                    async {
                        dependency.onSessionStarted()
                    }
                }
                    .awaitAll()
            }
            isInSession = true
        }
    }

    suspend fun onSessionEnded() = mutex.withLock {
        if (isInSession) {
            supervisorScope {
                registry.map { dependency ->
                    async {
                        dependency.onSessionEnded()
                    }
                }
                    .awaitAll()
            }

            isInSession = false
        }
    }
}
