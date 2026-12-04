package com.amillioncodelines.mypocket.walletcore.events.application;

import java.time.Duration;

/** Runs relay passes one at a time, keeping at most one pass waiting to run. */
public interface RelayTimer {

    /** Runs the pass as soon as possible, unless one is already waiting to run. */
    void runSoon(Runnable pass);

    /** Runs the pass after the delay, replacing any pass waiting to run. */
    void runIn(Duration delay, Runnable pass);
}
