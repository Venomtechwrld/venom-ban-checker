package com.venombanchecker.app;

import java.util.List;
import java.util.Map;

/**
 * Copy/share full result table (pure, JVM-tested). One builder for
 * Copy Full Result and Share Result so both always carry the exact
 * same complete table, beginning to end, with readable times.
 */
final class ResultTable {
    private ResultTable() {}

    static String statusLabel(String status) {
        if ("banned".equals(status)) return "Banned";
        if ("blocked".equals(status)) return "Official WhatsApp Required";
        if ("active".equals(status) || "not_banned".equals(status)) return "Not Banned";
        return "Unknown";
    }

    /**
     * Full table text. Labels are passed in already translated by
     * the caller for the fixed rows; ban-source rows keep their
     * source labels (BanData) so nothing genuine is renamed away.
     */
    static String build(String brand, String phoneLabel, String phone,
                        String countryLabel, String countryLine,
                        String statusRowLabel, String status,
                        String officialLabel, boolean needOfficialWa,
                        Map<String, Object> banInfo,
                        String checkedLabel, long checkedAtMs,
                        String statusText, String requiredText,
                        String notRequiredText, String unknownText,
                        Map<String, String> knownLabels,
                        String yesText, String noText) {
        StringBuilder b = new StringBuilder();
        b.append(brand).append("\n\n");
        b.append(phoneLabel).append(": ").append(phone == null ? "" : phone)
                .append('\n');
        if (countryLine != null && !countryLine.isEmpty()) {
            b.append(countryLabel).append(": ").append(countryLine).append('\n');
        }
        b.append(statusRowLabel).append(": ").append(statusText)
                .append('\n');
        b.append(officialLabel).append(": ")
                .append("unknown".equals(status) ? unknownText
                        : needOfficialWa ? requiredText : notRequiredText)
                .append('\n');
        for (String[] row : BanData.rows(banInfo)) {
            String label = knownLabels != null
                    && knownLabels.containsKey(row[0])
                    ? knownLabels.get(row[0]) : row[1];
            String value = "Yes".equals(row[2]) ? yesText
                    : "No".equals(row[2]) ? noText : row[2];
            b.append(label).append(": ").append(value).append('\n');
        }
        b.append("\n\n@venom_mod_bot");
        return b.toString();
    }

    static String build(String brand, String phoneLabel, String phone,
                        String countryLabel, String countryLine,
                        String statusRowLabel, String status,
                        String officialLabel, boolean needOfficialWa,
                        Map<String, Object> banInfo,
                        String checkedLabel, long checkedAtMs) {
        StringBuilder b = new StringBuilder();
        b.append(brand).append("\n\n");
        b.append(phoneLabel).append(": ").append(phone == null ? "" : phone)
                .append('\n');
        if (countryLine != null && !countryLine.isEmpty()) {
            b.append(countryLabel).append(": ").append(countryLine).append('\n');
        }
        b.append(statusRowLabel).append(": ").append(statusLabel(status))
                .append('\n');
        b.append(officialLabel).append(": ")
                .append("unknown".equals(status) ? "Unknown"
                        : needOfficialWa ? "Required" : "Not required")
                .append('\n');
        List<String[]> rows = BanData.rows(banInfo);
        for (String[] row : rows) {
            b.append(row[1]).append(": ").append(row[2]).append('\n');
        }
        b.append("\n\n@venom_mod_bot");
        return b.toString();
    }
}
