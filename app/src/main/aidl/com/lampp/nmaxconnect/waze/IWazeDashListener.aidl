package com.lampp.nmaxconnect.waze;

import android.os.Bundle;

// Waze NMAX pushes its snapshot here at most 5 times a second (WazeNav on the Waze side: keep the id in step).
oneway interface IWazeDashListener {
    void onUpdate(in Bundle snapshot) = 1;
}
