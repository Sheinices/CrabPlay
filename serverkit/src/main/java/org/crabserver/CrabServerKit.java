package org.crabserver;

import android.content.Context;

/** JNI bridge loaded from the installed CrabServer module by CrabPlay. */
public final class CrabServerKit {
    static {
        System.loadLibrary("crabserver_kit");
    }

    private CrabServerKit() {}

    public static native int nativeStartConfigured(
            Context context, int port, String directory, int webdav,
            String username, String password, String ffprobe, int prisma);

    public static native int nativeSetLanAddress(String address);

    public static native int nativeStop();

    public static native int nativePort();
}
