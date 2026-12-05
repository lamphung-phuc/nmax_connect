package com.lampp.nmaxconnect.waze;

import android.os.Bundle;
import android.view.Surface;
import com.lampp.nmaxconnect.waze.IWazeDashListener;

// Bound service our Waze NMAX build (com.lampp.wazenmax, tools/waze-patch) exposes: Waze's navigation snapshot and its
// live map rendered into the dash's Surface. Hand-written on the Waze side (WazeDashService): keep the ids in step.
interface IWazeDash {
    int getApiVersion() = 1;
    // Bundle keys: WazeSnapshot.of
    Bundle getSnapshot() = 2;
    void registerListener(IWazeDashListener listener) = 3;
    void unregisterListener(IWazeDashListener listener) = 4;
    // Waze renders its live map into this Surface instead of the phone's map view.
    void attachDashSurface(in Surface surface, int width, int height, int densityDpi) = 5;
    void detachDashSurface() = 6;
    // false while the rider has moved Waze's map back to the phone (the Dash/Phone button over Waze's map)
    boolean isDashShown() = 7;
    // API 2: drops a Waze report where the rider is (RtAlertItem.Type: 1 police, 2 accident, 3 jam, 5 hazard); false if Waze refused
    boolean report(int type) = 8;
    // API 3: zooms Waze's map one step in or out, as Android Auto's zoom buttons; false before Waze has a map
    boolean zoom(boolean zoomIn) = 9;
    // API 4: ends Waze's trip (NativeManager.stopNavigationNTV); false before Waze is up
    boolean stopNavigation() = 10;
}
