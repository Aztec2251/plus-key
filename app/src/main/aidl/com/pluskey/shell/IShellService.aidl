package com.pluskey.shell;

import com.pluskey.shell.IKeyListener;

interface IShellService {
    void destroy() = 16777114;
    String exec(String cmd) = 1;
    void startKeyMonitor(IKeyListener listener) = 2;
    void stopKeyMonitor() = 3;
    String inputReport() = 4;
}
