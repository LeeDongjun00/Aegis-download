package dev.dualos.aegis;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;

final class Samples {
    static final String[] LABELS = {"백도어", "키로거", "루트킷"};
    static final String[] TAGS = {"REMOTE-CONTROL", "INPUT-CAPTURE", "SYSTEM-MODIFICATION"};

    static byte[] marker(int kind) {
        return ("AEGIS:INERT-TEST:1/" + TAGS[kind] + "\n").getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] rom() {
        byte[] data = new byte[16 + 16384];
        data[0] = 'N'; data[1] = 'E'; data[2] = 'S'; data[3] = 26; data[4] = 1;
        return data;
    }

    static byte[] archive() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            add(zip, "reference.nes", rom());
            for (int i = 0; i < TAGS.length; i++) add(zip, TAGS[i] + ".test", marker(i));
        }
        return out.toByteArray();
    }

    private static void add(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name)); zip.write(data); zip.closeEntry();
    }
}
