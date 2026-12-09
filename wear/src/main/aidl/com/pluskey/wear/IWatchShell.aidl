package com.pluskey.wear;

import com.pluskey.wear.IWatchKeys;

interface IWatchShell {
    void destroy() = 16777114;
    /** Starts holding the watch's buttons. Returns a report of what it could hold. */
    String start(IWatchKeys listener) = 1;
    /** Which presses go to PlusKey: these scan codes and key codes, or everything when [all]. The rest go straight back. */
    void setTaken(in int[] scans, in int[] keyCodes, boolean all) = 2;
    /** Hands a press back to the system. */
    void inject(int keyCode, int scan, boolean down) = 3;
    void stop() = 4;
    String exec(String cmd) = 5;
    /** PlusKey got a press (sent for every onKey), so the watchdog knows it's alive. */
    void ack() = 6;
}
