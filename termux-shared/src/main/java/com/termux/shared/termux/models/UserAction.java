package com.termux.shared.termux.models;

public enum UserAction {

    CRASH_REPORT("laporan crash"),
    PLUGIN_EXECUTION_COMMAND("perintah eksekusi plugin");

    private final String name;

    UserAction(final String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

}
