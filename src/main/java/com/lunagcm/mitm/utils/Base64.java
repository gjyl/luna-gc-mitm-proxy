package com.lunagcm.mitm.utils;

public final class Base64 {
    public static String encode(byte[] data) {
        return java.util.Base64.getEncoder().encodeToString(data);
    }

    public static byte[] decode(String data) {
        return java.util.Base64.getDecoder().decode(data);
    }
}
