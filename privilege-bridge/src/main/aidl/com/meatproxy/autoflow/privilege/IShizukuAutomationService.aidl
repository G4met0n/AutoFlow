package com.meatproxy.autoflow.privilege;

interface IShizukuAutomationService {
    void destroy() = 16777114;
    String executeArgv(in String[] argv, long timeoutMs) = 1;
    String executeShell(String script, long timeoutMs) = 2;
    int getUid() = 3;
}
