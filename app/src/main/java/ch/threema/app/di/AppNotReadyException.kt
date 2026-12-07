package ch.threema.app.di

/**
 * May be thrown by a class that implements [SessionAware], if a method is called before the app is ready or after it is no longer ready (i.e.,
 * after the master key was locked again).
 *
 * This is somewhat similar to [ch.threema.localcrypto.exceptions.MasterKeyLockedException].
 */
class AppNotReadyException : IllegalStateException()
