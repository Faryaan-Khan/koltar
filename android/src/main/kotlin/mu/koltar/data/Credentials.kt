package mu.koltar.data

import mu.koltar.shared.DriverCredentials

/**
 * Driver tokens until Firebase anonymous sign-in and App Check are wired: none. The backend then
 * answers driver calls with `unauthenticated`, and reports wait in the offline queue.
 */
object NoDriverCredentials : DriverCredentials {
    override suspend fun idToken(): String? = null

    override suspend fun appCheckToken(): String? = null

    override suspend fun refresh(errorCode: String) = Unit
}
