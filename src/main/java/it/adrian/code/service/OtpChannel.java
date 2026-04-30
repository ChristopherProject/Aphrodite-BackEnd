package it.adrian.code.service;

/**
 * Delivery channel for one-time codes (registration OTP and password-reset
 * OTP). The user picks one at the start of the flow.
 */
public enum OtpChannel {
    EMAIL,
    SMS;

    /***
     *
     * @param raw user-supplied channel token (case-insensitive)
     * @return the matching enum value, defaulting to {@link #EMAIL} when null
     *         or unrecognised.
     */
    public static OtpChannel from(String raw) {
        if (raw == null) return EMAIL;
        return switch (raw.toLowerCase()) {
            case "sms" -> SMS;
            default -> EMAIL;
        };
    }
}
