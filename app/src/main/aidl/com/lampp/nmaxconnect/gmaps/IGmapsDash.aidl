package com.lampp.nmaxconnect.gmaps;

import android.view.Surface;
import com.lampp.nmaxconnect.gmaps.IGmapsNavListener;

// Bound service our patched Google Maps (app.morphe.android.apps.maps.nmaxconnect) exposes so it renders its
// live map into the dash's Surface. Mirrors the Waze Mod dash bridge (IWazeModData.attach/detachDashSurface).
interface IGmapsDash {
    int getApiVersion() = 1;
    // Maps' mapcore renderer draws into this Surface (the dash ImageReader) instead of its on-screen view.
    void attachDashSurface(in Surface surface, int width, int height, int densityDpi) = 2;
    void detachDashSurface() = 3;
    // API 2: Maps' navigation state while it guides, pushed about once a second; null stops it.
    void setNavListener(IGmapsNavListener listener) = 4;
    // API 3: whether the map is on the dash now. Maps hands it over only while it navigates and the rider has not
    // taken it back to the phone (the Show map / To dash button Maps shows while navigating).
    boolean isMapOnDash() = 5;
    // API 4: one zoom step on the dash map (a pinch into Maps' map container); false while the phone has the map
    boolean zoom(boolean zoomIn) = 6;
    // API 5: ends Maps' trip (the Exit navigation action of its own navigation notification); false when not navigating
    boolean stopNavigation() = 7;
    // Maps' own Settings → NMAX patch holds the rider's options (portrait on the dash, picture-in-picture).
}
