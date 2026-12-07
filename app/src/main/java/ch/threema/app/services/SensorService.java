package ch.threema.app.services;

import ch.threema.app.listeners.SensorListener;

public interface SensorService {
    void registerSensors(String tag, SensorListener sensorListener, boolean useAccelerometer);

    void registerSensors(String tag, SensorListener sensorListener);

    void unregisterSensors(String tag);

    boolean isSensorRegistered(String tag);
}
