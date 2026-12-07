package ch.threema.app.listeners;

import androidx.annotation.AnyThread;

public interface SynchronizeContactsListener {
    @AnyThread
    default void onStarted() {}

    /**
     * Called when the contact sync finishes (successfully or unsuccessfully)
     */
    @AnyThread
    default void onFinished() {}
}
