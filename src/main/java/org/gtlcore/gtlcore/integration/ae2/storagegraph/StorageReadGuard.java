package org.gtlcore.gtlcore.integration.ae2.storagegraph;

/** Cooperate with the native network's mount queue even when enumerating its leaves directly. */
public interface StorageReadGuard {

    boolean gtlcore$isDetached();

    void gtlcore$setDetached(boolean detached);

    boolean gtlcore$mountsBusy();

    boolean gtlcore$beginRead();

    void gtlcore$endRead();
}
