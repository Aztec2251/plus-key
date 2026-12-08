package com.pluskey.wear;

oneway interface IWatchKeys {
    /** A press on a button PlusKey holds. [held]: the system didn't get it, so PlusKey must hand it back if unused. */
    void onKey(int scan, int keyCode, boolean down, boolean held);
}
