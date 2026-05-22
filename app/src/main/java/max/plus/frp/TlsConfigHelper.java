package max.plus.frp;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Helper class for parsing and generating TLS configuration in frpc config text.
 * Supports TOML, INI, YAML, and JSON formats.
 */
public class TlsConfigHelper {
    private static final String TAG = "TlsConfigHelper";

    private static final String CERT_FILE_NAME = "client.crt";
    private static final String KEY_FILE_NAME = "client.key";
    private static final String CA_FILE_NAME = "ca.crt";

    public boolean enable;
    public String certFilePath;
    public String keyFilePath;
    public String trustedCaFilePath;

    public TlsConfigHelper() {
        this.enable = true;
        this.certFilePath = null;
        this.keyFilePath = null;
        this.trustedCaFilePath = null;
    }

    /**
     * Parse TLS settings from existing config text based on format.
     */
    public static TlsConfigHelper parseFromConfig(String cfg, String format) {
        TlsConfigHelper helper = new TlsConfigHelper();
        if (cfg == null || cfg.isEmpty()) return helper;

        String fmt = format != null ? format.toLowerCase() : "toml";
        switch (fmt) {
            case "toml":
                parseToml(cfg, helper);
                break;
            case "ini":
                parseIni(cfg, helper);
                break;
            case "yaml":
            case "yml":
                parseYaml(cfg, helper);
                break;
            case "json":
                parseJson(cfg, helper);
                break;
        }
        return helper;
    }

    private static void parseToml(String cfg, TlsConfigHelper helper) {
        helper.enable = !boolValue(cfg, "(?m)(?:transport\\.tls\\.enable|tlsEnable)\\s*=\\s*(false)", false);
        helper.certFilePath = stringValue(cfg, "(?m)(?:transport\\.tls\\.certFile|certFile)\\s*=\\s*\"([^\"]+)\"");
        helper.keyFilePath = stringValue(cfg, "(?m)(?:transport\\.tls\\.keyFile|keyFile)\\s*=\\s*\"([^\"]+)\"");
        helper.trustedCaFilePath = stringValue(cfg, "(?m)(?:transport\\.tls\\.trustedCaFile|trustedCaFile)\\s*=\\s*\"([^\"]+)\"");
    }

    private static void parseIni(String cfg, TlsConfigHelper helper) {
        helper.enable = !boolValue(cfg, "(?m)tls_enable\\s*=\\s*(false)", false);
        helper.certFilePath = stringValue(cfg, "(?m)tls_cert_file\\s*=\\s*([^\\s#;]+)");
        helper.keyFilePath = stringValue(cfg, "(?m)tls_key_file\\s*=\\s*([^\\s#;]+)");
        helper.trustedCaFilePath = stringValue(cfg, "(?m)tls_trusted_ca_file\\s*=\\s*([^\\s#;]+)");
    }

    private static void parseYaml(String cfg, TlsConfigHelper helper) {
        helper.enable = !boolValue(cfg, "(?m)^\\s*enable:\\s*(false)", false);
        helper.certFilePath = stringValue(cfg, "(?m)^\\s*certFile:\\s*\"?([^\"\\n]+)\"?");
        helper.keyFilePath = stringValue(cfg, "(?m)^\\s*keyFile:\\s*\"?([^\"\\n]+)\"?");
        helper.trustedCaFilePath = stringValue(cfg, "(?m)^\\s*trustedCaFile:\\s*\"?([^\"\\n]+)\"?");
    }

    private static void parseJson(String cfg, TlsConfigHelper helper) {
        helper.enable = !boolValue(cfg, "\"enable\"\\s*:\\s*(false)", false);
        helper.certFilePath = stringValue(cfg, "\"certFile\"\\s*:\\s*\"([^\"]+)\"");
        helper.keyFilePath = stringValue(cfg, "\"keyFile\"\\s*:\\s*\"([^\"]+)\"");
        helper.trustedCaFilePath = stringValue(cfg, "\"trustedCaFile\"\\s*:\\s*\"([^\"]+)\"");
    }

    private static String stringValue(String cfg, String regex) {
        Matcher m = Pattern.compile(regex).matcher(cfg);
        return m.find() ? m.group(1).trim() : null;
    }

    private static boolean boolValue(String cfg, String regex, boolean defaultVal) {
        Matcher m = Pattern.compile(regex).matcher(cfg);
        return m.find() ? Boolean.parseBoolean(m.group(1).trim()) : defaultVal;
    }

    /**
     * Apply TLS settings to config text. Updates existing TLS config or inserts new.
     */
    public String applyToConfig(String cfg, String format) {
        if (cfg == null) return cfg;

        String fmt = format != null ? format.toLowerCase() : "toml";
        switch (fmt) {
            case "toml":
                return applyToml(cfg);
            case "ini":
                return applyIni(cfg);
            case "yaml":
            case "yml":
                return applyYaml(cfg);
            case "json":
                return applyJson(cfg);
        }
        return cfg;
    }

    private String applyToml(String cfg) {
        String result = cfg;

        // Remove existing top-level tlsEnable / disableCustomTLSFirstByte
        result = result.replaceAll("(?m)^tlsEnable\\s*=.*\\n?", "");
        result = result.replaceAll("(?m)^disableCustomTLSFirstByte\\s*=.*\\n?", "");

        // Remove existing [transport.tls] section
        result = result.replaceAll("(?m)^\\[transport\\.tls\\][^\\[]*", "");

        // Remove dotted transport.tls.* lines
        result = result.replaceAll("(?m)^transport\\.tls\\.[a-zA-Z]+\\s*=.*\\n?", "");

        result = result.replaceAll("\\n{3,}", "\n\n");

        // Build new TLS section
        StringBuilder tlsSection = new StringBuilder();
        tlsSection.append("[transport.tls]\n");
        tlsSection.append("enable = ").append(enable).append("\n");
        if (certFilePath != null && !certFilePath.isEmpty()) {
            tlsSection.append("certFile = \"").append(certFilePath).append("\"\n");
        }
        if (keyFilePath != null && !keyFilePath.isEmpty()) {
            tlsSection.append("keyFile = \"").append(keyFilePath).append("\"\n");
        }
        if (trustedCaFilePath != null && !trustedCaFilePath.isEmpty()) {
            tlsSection.append("trustedCaFile = \"").append(trustedCaFilePath).append("\"\n");
        }

        // Insert before [[proxies]] if exists, otherwise append
        int proxiesIdx = result.indexOf("[[proxies]]");
        if (proxiesIdx >= 0) {
            result = result.substring(0, proxiesIdx) + tlsSection.toString() + "\n" + result.substring(proxiesIdx);
        } else {
            result = trimTrailing(result) + "\n\n" + tlsSection.toString();
        }

        return result;
    }

    private String applyIni(String cfg) {
        String result = cfg;

        // Remove existing TLS keys under [common]
        result = result.replaceAll("(?m)^tls_enable\\s*=.*\\n?", "");
        result = result.replaceAll("(?m)^tls_cert_file\\s*=.*\\n?", "");
        result = result.replaceAll("(?m)^tls_key_file\\s*=.*\\n?", "");
        result = result.replaceAll("(?m)^tls_trusted_ca_file\\s*=.*\\n?", "");
        result = result.replaceAll("(?m)^disable_custom_tls_first_byte\\s*=.*\\n?", "");

        result = result.replaceAll("\\n{3,}", "\n\n");

        // Build TLS keys
        StringBuilder tlsKeys = new StringBuilder();
        tlsKeys.append("tls_enable = ").append(enable).append("\n");
        if (certFilePath != null && !certFilePath.isEmpty()) {
            tlsKeys.append("tls_cert_file = ").append(certFilePath).append("\n");
        }
        if (keyFilePath != null && !keyFilePath.isEmpty()) {
            tlsKeys.append("tls_key_file = ").append(keyFilePath).append("\n");
        }
        if (trustedCaFilePath != null && !trustedCaFilePath.isEmpty()) {
            tlsKeys.append("tls_trusted_ca_file = ").append(trustedCaFilePath).append("\n");
        }

        // Insert after [common] section header
        int commonIdx = result.indexOf("[common]");
        if (commonIdx >= 0) {
            int insertPos = result.indexOf('\n', commonIdx);
            if (insertPos < 0) insertPos = result.length();
            result = result.substring(0, insertPos + 1) + tlsKeys.toString() + result.substring(insertPos + 1);
        } else {
            result = "[common]\n" + tlsKeys.toString() + "\n" + result;
        }

        return result;
    }

    private String applyYaml(String cfg) {
        String result = cfg;

        // Remove existing transport.tls section
        result = result.replaceAll("(?m)^\\s{2}tls:\\s*\\n(\\s{4}enable:.*\\n|\\s{4}certFile:.*\\n|\\s{4}keyFile:.*\\n|\\s{4}trustedCaFile:.*\\n)*", "");

        // Remove top-level tlsEnable
        result = result.replaceAll("(?m)^tlsEnable:.*\\n?", "");
        result = result.replaceAll("(?m)^disableCustomTLSFirstByte:.*\\n?", "");

        result = result.replaceAll("\\n{3,}", "\n\n");

        // Build TLS YAML block
        StringBuilder tlsBlock = new StringBuilder();
        tlsBlock.append("transport:\n");
        tlsBlock.append("  tls:\n");
        tlsBlock.append("    enable: ").append(enable).append("\n");
        if (certFilePath != null && !certFilePath.isEmpty()) {
            tlsBlock.append("    certFile: \"").append(certFilePath).append("\"\n");
        }
        if (keyFilePath != null && !keyFilePath.isEmpty()) {
            tlsBlock.append("    keyFile: \"").append(keyFilePath).append("\"\n");
        }
        if (trustedCaFilePath != null && !trustedCaFilePath.isEmpty()) {
            tlsBlock.append("    trustedCaFile: \"").append(trustedCaFilePath).append("\"\n");
        }

        // Insert before proxies: section if exists, otherwise append
        int proxiesIdx = result.indexOf("proxies:");
        if (proxiesIdx >= 0) {
            result = result.substring(0, proxiesIdx) + tlsBlock.toString() + "\n" + result.substring(proxiesIdx);
        } else {
            result = trimTrailing(result) + "\n\n" + tlsBlock.toString();
        }

        return result;
    }

    private String applyJson(String cfg) {
        String result = cfg;

        // Remove existing "tls" object under "transport"
        result = result.replaceAll("\"tls\"\\s*:\\s*\\{[^}]*\\}", "");

        // Remove top-level tlsEnable / disableCustomTLSFirstByte
        result = result.replaceAll("\"tlsEnable\"\\s*:\\s*(true|false)\\s*,?\\s*", "");
        result = result.replaceAll("\"disableCustomTLSFirstByte\"\\s*:\\s*(true|false)\\s*,?\\s*", "");

        // Clean up trailing commas before closing braces
        result = result.replaceAll(",\\s*\\}", "}");
        result = result.replaceAll(",\\s*\\]", "]");

        // Build TLS JSON object
        StringBuilder tlsObj = new StringBuilder();
        tlsObj.append("\"tls\": {");
        tlsObj.append("\"enable\": ").append(enable);
        if (certFilePath != null && !certFilePath.isEmpty()) {
            tlsObj.append(", \"certFile\": \"").append(certFilePath).append("\"");
        }
        if (keyFilePath != null && !keyFilePath.isEmpty()) {
            tlsObj.append(", \"keyFile\": \"").append(keyFilePath).append("\"");
        }
        if (trustedCaFilePath != null && !trustedCaFilePath.isEmpty()) {
            tlsObj.append(", \"trustedCaFile\": \"").append(trustedCaFilePath).append("\"");
        }
        tlsObj.append("}");

        // Insert into "transport" object if exists, otherwise create it
        if (result.contains("\"transport\"")) {
            int transportIdx = result.indexOf("\"transport\"");
            int braceStart = result.indexOf('{', transportIdx);
            if (braceStart > 0) {
                result = result.substring(0, braceStart + 1) + tlsObj.toString() + ", " + result.substring(braceStart + 1);
            }
        } else {
            int lastBrace = result.lastIndexOf('}');
            if (lastBrace > 0) {
                result = result.substring(0, lastBrace) + ", \"transport\": {" + tlsObj.toString() + "}}";
            }
        }

        return result;
    }

    /**
     * Copy a certificate file from content URI to the config's private directory.
     * Returns the absolute path of the copied file, or null on failure.
     */
    public static String copyCertFile(Context context, Uri sourceUri, String configUid, String targetFileName) {
        try {
            File typeRoot = new File(context.getFilesDir(), "frpc");
            File uidDir = new File(typeRoot, configUid);
            if (!uidDir.exists()) {
                uidDir.mkdirs();
            }
            File target = new File(uidDir, targetFileName);
            InputStream is = context.getContentResolver().openInputStream(sourceUri);
            if (is == null) return null;
            try {
                FileOutputStream fos = new FileOutputStream(target);
                try {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = is.read(buf)) > 0) {
                        fos.write(buf, 0, len);
                    }
                    fos.flush();
                } finally {
                    fos.close();
                }
            } finally {
                is.close();
            }
            return target.getAbsolutePath();
        } catch (Exception e) {
            Log.e(TAG, "Failed to copy cert file: " + e.getMessage(), e);
            return null;
        }
    }

    public static String getCertFileName() { return CERT_FILE_NAME; }
    public static String getKeyFileName() { return KEY_FILE_NAME; }
    public static String getCaFileName() { return CA_FILE_NAME; }

    private static String trimTrailing(String s) {
        int len = s.length();
        while (len > 0 && s.charAt(len - 1) <= ' ') {
            len--;
        }
        return s.substring(0, len);
    }
}
