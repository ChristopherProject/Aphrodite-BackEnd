package it.adrian.code.util;

public final class PhoneFormatter {

    private PhoneFormatter() {}

    public static String format(String rawNumber) {
        if (rawNumber == null || rawNumber.length() < 11) return rawNumber;
        StringBuilder sb = new StringBuilder(rawNumber);
        sb.insert(3, ' ');
        sb.insert(7, ' ');
        sb.insert(11, ' ');
        return sb.toString();
    }
}
