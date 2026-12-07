package ch.threema.app.webclient.manager;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import androidx.annotation.AnyThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import ch.threema.app.di.JavaCompatSessionAware;
import ch.threema.app.utils.executor.HandlerExecutor;
import ch.threema.app.webclient.services.ServicesContainer;
import ch.threema.app.webclient.services.WebClientSessionService;
import ch.threema.app.webclient.services.WebClientSessionServiceImpl;

@AnyThread
public class WebClientServiceManager implements JavaCompatSessionAware {
    // Services used by web client services
    @NonNull
    final private ServicesContainer services;

    // Lazily created Session service instance
    @Nullable
    private WebClientSessionServiceImpl sessionService;

    // Handler on top of the web client's worker thread
    @NonNull
    private final HandlerExecutor handler;

    public WebClientServiceManager(@NonNull final ServicesContainer services) {
        this.services = services;

        // Start the handler thread for all web client related work
        //
        // Note: We currently don't ever stop this thread. However, a single
        // idle thread should not be a big issue for performance or memory.
        // If we wanted to optimize this, we could stop the thread when Threema
        // Web is disabled, and start it again when it's re-enabled. However, that
        // might be a source of errors if Threema Web is somehow enabled
        // without starting the thread.
        // Worker thread used within most of the web client code
        HandlerThread handlerThread = new HandlerThread("WCWorker");
        handlerThread.start();
        final Looper looper = handlerThread.getLooper();
        final Handler parent;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            parent = Handler.createAsync(looper);
        } else {
            parent = new Handler(looper);
        }
        this.handler = new HandlerExecutor(parent);
    }

    /**
     * Return the web client worker thread handler.
     */
    @NonNull
    public HandlerExecutor getHandler() {
        return this.handler;
    }

    /**
     * Return or lazily create a new session service.
     */
    @NonNull
    public WebClientSessionService getWebClientSessionService() {
        if (this.sessionService == null) {
            this.sessionService = new WebClientSessionServiceImpl(this.handler, this.services);
        }
        return this.sessionService;
    }

    @WorkerThread
    @Override
    public void onSessionEndedJavaCompat() {
        services.reset();
        if (sessionService != null) {
            sessionService.reset();
            sessionService = null;
        }
    }
}
