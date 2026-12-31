package org.gtlcore.gtlcore.network;

/** One pending request per action per player. Only the server thread accesses this state. */
final class TerminalAeRequests<C, I> {

    private boolean scan;
    private C connect;
    private I inspect;
    private long nextScan;
    private long nextConnect;
    private long nextInspect;
    private long nextCollection;

    void requestScan() {
        scan = true;
    }

    void requestConnect(C request) {
        connect = request;
    }

    void cancelConnect() {
        connect = null;
    }

    void requestInspect(I request) {
        inspect = request;
    }

    boolean takeScan(long tick) {
        if (!scan || tick < nextScan) return false;
        scan = false;
        nextScan = tick + 20;
        return true;
    }

    C takeConnect(long tick) {
        if (connect == null || tick < nextConnect) return null;
        C request = connect;
        connect = null;
        nextConnect = tick + 5;
        return request;
    }

    I takeInspect(long tick) {
        if (inspect == null || tick < nextInspect) return null;
        I request = inspect;
        inspect = null;
        nextInspect = tick + 2;
        return request;
    }

    // A different node, request ID, or invalidated page must never reset this budget.
    boolean canCollect(long tick) {
        return tick >= nextCollection;
    }

    void collected(long tick) {
        nextCollection = tick + 20;
    }
}
