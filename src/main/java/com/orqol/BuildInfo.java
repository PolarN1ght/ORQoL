package com.orqol;

/** Production never accepts a runtime override of its edition. */
public final class BuildInfo {
    private BuildInfo() {}
    public static boolean release() { return true; }
    public static boolean probe() { return false; }
}
