package dev.dualos.aegis;

import java.nio.ByteBuffer;
import java.io.IOException;

final class NativeInspection {
    static {System.loadLibrary("aegisinspect");}
    static native String match(ByteBuffer bytes)throws IOException;
    static native long decode(int source,int target);
}
