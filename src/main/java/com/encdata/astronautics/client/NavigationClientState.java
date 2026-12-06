package com.encdata.astronautics.client;

public final class NavigationClientState {
    private static volatile boolean enabled;

    private NavigationClientState() {}

    public static void set(boolean value) {
        enabled = value;
    }

    public static boolean enabled() {
        return enabled;
    }

    static void reset() {
        enabled = false;
    }
}
