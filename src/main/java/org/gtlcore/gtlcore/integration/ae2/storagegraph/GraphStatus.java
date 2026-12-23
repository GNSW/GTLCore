package org.gtlcore.gtlcore.integration.ae2.storagegraph;

/** Partial graphs can only supply a lower bound, never an exact stock result. */
public enum GraphStatus {
    COMPLETE,
    INCOMPLETE_NODE_LIMIT,
    INCOMPLETE_EDGE_LIMIT
}
