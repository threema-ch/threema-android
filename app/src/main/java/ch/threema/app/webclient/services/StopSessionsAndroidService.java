package ch.threema.app.webclient.services;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import org.slf4j.Logger;

import ch.threema.app.managers.ServiceManager;
import ch.threema.app.webclient.services.instance.DisconnectContext;
import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

/**
 * Simple service to stop all webclient sessions - to be used from the persistent notification
 */
public class StopSessionsAndroidService extends Service {
    private static final Logger logger = getThreemaLogger("StopSessionsAndroidService");

    private WebClientSessionService webClientSessionService;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            webClientSessionService = ServiceManager.require().getWebClientServiceManager().getWebClientSessionService();
        } catch (Exception e) {
            logger.error("Exception", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (webClientSessionService != null) {
            webClientSessionService.stopAll(DisconnectContext.byUs(DisconnectContext.REASON_SESSION_STOPPED));
        }

        stopSelf();

        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
