package com.karolex.hydrodynamics.grid.api;

import java.util.List;
import java.util.Map;

/**
 * One network element as the block graph sees it: a chain of pipe or wire blocks, a tank region, or
 * one device block. Ids are never reused. `blocks` lists every block of the element (the engine
 * shares stored quantities among them when elements merge or split). `params` holds the element's
 * parameters (see {@link ElementKind}); missing keys take the kind's defaults.
 */
public record ElementSpec(long id, ElementKind kind, Map<String, Double> params, List<BlockPos> blocks, List<PortSpec> ports) {
    public double param(String key) {
        Double v = params.get(key);
        return v != null ? v : kind.defaultParam(key);
    }
}
