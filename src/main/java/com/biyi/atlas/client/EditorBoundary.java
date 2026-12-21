package com.biyi.atlas.client;

import com.biyi.atlas.map.RegionPartition;
import java.util.List;

final class EditorBoundary {
    private EditorBoundary() {}
    static boolean encloses(List<double[]> outer, List<double[]> inner) {
        return RegionPartition.encloses(outer,inner);
    }
}
