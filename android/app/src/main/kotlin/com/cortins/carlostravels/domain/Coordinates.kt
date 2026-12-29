package com.cortins.carlostravels.domain

/** A position worth putting on a map: finite, in range and not the "no fix" point 0,0. */
fun isRealPosition(lat: Double, lng: Double): Boolean =
    // NaN is in no range, so it is rejected too.
    lat in -90.0..90.0 && lng in -180.0..180.0 && (lat != 0.0 || lng != 0.0)
