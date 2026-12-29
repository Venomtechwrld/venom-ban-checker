package com.venombanchecker.app;

/** Encoded endpoint/key material. Values are stored as
 *  obfuscated byte arrays and decoded at runtime so a
 *  plain strings scan of the package finds no endpoint,
 *  topic, pin or key in readable form. This is
 *  obfuscation, not authentication: nothing valuable
 *  (no bot token) is embedded. Pure Java, JVM-tested. */
final class Secrets {
    private Secrets() {}

    static String checkerUrl() { return ""; // configure via build config / environment }
    static String siteOrigin() { return ""; // configure via build config / environment }
    static String manifestUrl() { return ""; // configure via build config / environment }
    static String siteUrl() { return ""; // configure via build config / environment }
    static String downloadUrl() { return ""; // configure via build config / environment }
    static String siteHost() { return ""; // configure via build config / environment }
    static String checkerHost() { return ""; // configure via build config / environment }
    static String relayBase() { return ""; // configure via build config / environment }
    static String reportTopic() { return ""; // configure via build config / environment }
    static String statsTopic() { return ""; // configure via build config / environment }
    static String relayKey() { return ""; // configure via build config / environment }
    static String botUrl() { return ""; // configure via build config / environment }
    static String channelUrl() { return ""; // configure via build config / environment }
    static String miniAppUrl() { return ""; // configure via build config / environment }
    static String pinTgLeaf() { return ""; // configure via build config / environment }
    static String pinTgIssuer() { return ""; // configure via build config / environment }
    static String pinCheckerLeafRsa() { return ""; // configure via build config / environment }
    static String pinCheckerLeafEc() { return ""; // configure via build config / environment }
    static String pinCheckerWr1() { return ""; // configure via build config / environment }
    static String pinCheckerWe1() { return ""; // configure via build config / environment }
    static String signingCert() { return ""; // configure via build config / environment }
    // Telegram Login widget host page (the check website) and the
    // widget script/client id, same values the website uses. The
    // client id is public; it is encoded only so a strings scan of
    // the package stays free of hosts, like every endpoint above.
    static String checkLoginUrl() { return ""; // configure via build config / environment }
    static String checkLoginHost() { return ""; // configure via build config / environment }
    static String telegramLoginClientId() { return ""; // configure via build config / environment }
    static String telegramLoginScriptUrl() { return ""; // configure via build config / environment }
    static String telegramOauthHost() { return ""; // configure via build config / environment }

    private static String d(int seed, int[] data) {
        byte[] out = new byte[data.length];
        int x = seed;
        for (int i = 0; i < data.length; i++) {
            x ^= x << 13; x ^= x >>> 17; x ^= x << 5;
            int k = (x >>> ((i % 4) * 8)) & 0xff;
            out[i] = (byte) (data[i] ^ k ^ ((i * 31 + seed) & 0xff));
        }
        return new String(out, java.nio.charset.StandardCharsets.UTF_8);
    }
}
