package com.lampp.nmaxconnect.gmaps;

import android.os.Bundle;

// Our patched Google Maps pushes its navigation state here, as a Bundle with Waze Mod's snapshot keys
// (WazeSnapshot.of reads it). Hand-written on the Maps side (GmapsDashNav): keep the id in step.
oneway interface IGmapsNavListener {
    void onNav(in Bundle snapshot) = 1;
}
