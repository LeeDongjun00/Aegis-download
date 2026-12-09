package dev.dualos.aegis;
import android.os.ParcelFileDescriptor;
interface IInspect {
    String inspect(in ParcelFileDescriptor source, String name, String reference, int member, in ParcelFileDescriptor stage, in ParcelFileDescriptor scratch);
}
