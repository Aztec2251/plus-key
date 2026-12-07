package com.pluskey.shell;

oneway interface IKeyListener {
    void onRawKey(int code, int value, String device);
}
