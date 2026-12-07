package ch.threema.app.stores

import ch.threema.app.di.SessionAware
import ch.threema.domain.stores.OnPremApiAuthTokenStore
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.days
import kotlin.time.TimeSource

@Suppress("unused")
class OnPremApiAuthTokenStoreImpl(
    private val timeSource: TimeSource.WithComparableMarks,
) : OnPremApiAuthTokenStore, SessionAware {

    private var authToken: String? = null
    private var createdAt: ComparableTimeMark? = null

    override var token: String?
        get() {
            val createdAt = createdAt
                ?: return null
            if (createdAt.elapsedNow() > 1.days) {
                authToken = null
                this.createdAt = null
                return null
            }
            return authToken
        }
        set(value) {
            authToken = value
            createdAt = if (value != null) timeSource.markNow() else null
        }

    override suspend fun onSessionEnded() {
        token = null
        createdAt = null
    }
}
