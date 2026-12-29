package com.bg7yoz.ft8cn.log;

import android.util.Base64;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.zip.GZIPOutputStream;

/**
 * 在应用内完成 LoTW 的 TQSL 签名，生成 .tq8 文件。
 *
 * <p>格式参考 TrustedQSL：gzip 压缩文本，包含 TQSL_IDENT、tCERT、
 * tSTATION 和 tCONTACT 四部分，使用 .p12 证书中的 RSA 私钥按
 * SHA1withRSA 对规范化后的 QSO 数据签名。</p>
 */
public class LoTWTq8Signer {
    public static final String LOTW_UPLOAD_URL = "https://lotw.arrl.org/lotw/upload";
    private static final String TQSL_IDENT =
            "TQSL V2.8.6 Lib: V2.8.6 Config: V11.34 AllowDupes: false";
    private static final String SIGN_FIELD = "SIGN_LOTW_V2.0";

    public static class Station {
        public String call = "";
        public String dxcc = "";
        public String grid = "";
        public String ituz = "";
        public String cqz = "";
    }

    public static class CertInfo {
        public String callsign = "";
        public String dxcc = "";
        public String validFrom = "";
        public String validTo = "";
    }

    public static class Result {
        public byte[] tq8;
        public int count;
        public final List<String> skipped = new ArrayList<>();
    }

    private static class KeyEntry {
        PrivateKey key;
        X509Certificate cert;
    }

    /**
     * 读取 .p12 证书中的私钥和证书
     */
    private static KeyEntry loadKeyEntry(byte[] p12, String password) throws Exception {
        if (password != null && !password.isEmpty()) {
            try {
                return loadKeyEntryKeyStore(p12, password);
            } catch (Exception ignored) {
                // 再尝试兼容解析器
            }
        }
        try {
            Pkcs12Compat.KeyMaterial km = Pkcs12Compat.load(p12,
                    password == null ? "" : password);
            KeyEntry entry = new KeyEntry();
            entry.key = km.key;
            entry.cert = km.cert;
            return entry;
        } catch (Exception fallbackError) {
            try {
                return loadKeyEntryKeyStore(p12, password == null ? "" : password);
            } catch (Exception ignored) {
                throw fallbackError;
            }
        }
    }

    private static KeyEntry loadKeyEntryKeyStore(byte[] p12, String password) throws Exception {
        char[] pwd = password == null ? new char[0] : password.toCharArray();
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(new ByteArrayInputStream(p12), pwd);
        Enumeration<String> aliases = ks.aliases();
        while (aliases.hasMoreElements()) {
            String alias = aliases.nextElement();
            if (!ks.isKeyEntry(alias)) continue;
            Key key = ks.getKey(alias, pwd);
            if (!(key instanceof PrivateKey)) continue;
            java.security.cert.Certificate[] chain = ks.getCertificateChain(alias);
            X509Certificate cert = null;
            if (chain != null && chain.length > 0
                    && chain[0] instanceof X509Certificate) {
                cert = (X509Certificate) chain[0];
            } else {
                java.security.cert.Certificate c = ks.getCertificate(alias);
                if (c instanceof X509Certificate) cert = (X509Certificate) c;
            }
            if (cert != null) {
                KeyEntry entry = new KeyEntry();
                entry.key = (PrivateKey) key;
                entry.cert = cert;
                return entry;
            }
        }
        throw new Exception("证书文件中没有找到私钥和证书");
    }

    private static String extractOid(String dn, String oid) {
        if (dn == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?i)(?:OID\\.)?" + oid.replace(".", "\\.") + "=([^,]*)").matcher(dn);
        if (!m.find()) return "";
        String value = m.group(1).trim();
        // 自定义 OID 的属性值可能以 #DER 十六进制形式输出
        if (value.startsWith("#")) {
            try {
                byte[] b = new byte[(value.length() - 1) / 2];
                for (int i = 0; i < b.length; i++) {
                    b[i] = (byte) Integer.parseInt(
                            value.substring(1 + i * 2, 3 + i * 2), 16);
                }
                if (b.length >= 2) {
                    int pos = 1;
                    int len = b[pos++] & 0xff;
                    if ((len & 0x80) != 0) {
                        int n = len & 0x7f;
                        len = 0;
                        for (int i = 0; i < n && pos < b.length; i++) {
                            len = (len << 8) | (b[pos++] & 0xff);
                        }
                    }
                    if (pos + len <= b.length) {
                        return new String(b, pos, len, StandardCharsets.UTF_8).trim();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return value;
    }

    /**
     * 从 .p12 证书读取呼号、DXCC 和有效期，用于界面自动填充
     */
    public static CertInfo readCertInfo(byte[] p12, String password) throws Exception {
        KeyEntry entry = loadKeyEntry(p12, password);
        X509Certificate cert = entry.cert;
        CertInfo info = new CertInfo();
        String dn = cert.getSubjectX500Principal().getName();
        info.callsign = extractOid(dn, "1.3.6.1.4.1.12348.1.1");
        info.dxcc = extractOid(dn, "1.3.6.1.4.1.12348.1.4");
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        info.validFrom = fmt.format(cert.getNotBefore());
        info.validTo = fmt.format(cert.getNotAfter());
        return info;
    }

    private static String wrap64(String base64NoWrap) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base64NoWrap.length(); i += 64) {
            sb.append(base64NoWrap, i, Math.min(i + 64, base64NoWrap.length()));
            sb.append('\n');
        }
        return sb.toString();
    }

    private static void appendField(StringBuilder sb, String name, String value) {
        if (value == null || value.isEmpty()) return;
        sb.append('<').append(name).append(':').append(value.length()).append('>')
                .append(value).append('\n');
    }

    private static String lotwMode(String mode) {
        if (mode == null) return "";
        String m = mode.trim().toUpperCase(Locale.US);
        if (m.equals("USB") || m.equals("LSB") || m.equals("J3E")) return "SSB";
        if (m.equals("A3E")) return "AM";
        if (m.equals("PSK")) return "PSK31";
        return m;
    }

    private static String[] splitDateTime(String combined) {
        String date = "";
        String time = "";
        if (combined != null) {
            String s = combined.trim();
            int sep = s.indexOf('-');
            if (sep > 0) {
                date = s.substring(0, sep).trim();
                time = s.substring(sep + 1).trim();
            } else if (s.length() > 8) {
                date = s.substring(0, 8).trim();
                time = s.substring(8).trim();
            }
        }
        return new String[]{date, time};
    }

    private static String formatDate(String raw) {
        String d = raw == null ? "" : raw.trim();
        if (d.length() == 8 && d.matches("\\d{8}")) {
            return d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8);
        }
        return d;
    }

    private static String formatTime(String raw) {
        String t = raw == null ? "" : raw.replace(":", "").replace("Z", "").trim();
        if (t.length() == 4) t += "00";
        if (t.length() != 6 || !t.matches("\\d{6}")) return "";
        return t.substring(0, 2) + ":" + t.substring(2, 4) + ":" + t.substring(4, 6) + "Z";
    }

    /**
     * 对一组日志生成 LoTW 上传用的 .tq8 文件内容
     */
    public static Result buildTq8(List<QSLRecordStr> records, byte[] p12,
                                  String password, Station station) throws Exception {
        KeyEntry entry = loadKeyEntry(p12, password);
        CertInfo certInfo = readCertInfo(p12, password);
        String call = station.call == null ? "" : station.call.trim().toUpperCase(Locale.US);
        String dxcc = station.dxcc == null ? "" : station.dxcc.trim();
        String grid = station.grid == null ? "" : station.grid.trim().toUpperCase(Locale.US);
        String ituz = station.ituz == null ? "" : station.ituz.trim();
        String cqz = station.cqz == null ? "" : station.cqz.trim();
        if (call.isEmpty()) call = certInfo.callsign.toUpperCase(Locale.US);
        if (dxcc.isEmpty()) dxcc = certInfo.dxcc;
        if (call.isEmpty() || dxcc.isEmpty() || grid.isEmpty()
                || ituz.isEmpty() || cqz.isEmpty()) {
            throw new Exception("请填写完整的站点呼号、DXCC、网格、ITU 区、CQ 区");
        }

        String certB64 = wrap64(Base64.encodeToString(entry.cert.getEncoded(), Base64.NO_WRAP));
        StringBuilder out = new StringBuilder();
        out.append("<TQSL_IDENT:").append(TQSL_IDENT.length()).append('>')
                .append(TQSL_IDENT).append('\n');
        out.append("\n<Rec_Type:5>tCERT\n<CERT_UID:1>1\n");
        out.append("<CERTIFICATE:").append(certB64.length()).append('>')
                .append(certB64).append("<eor>\n");

        out.append("\n<Rec_Type:8>tSTATION\n<STATION_UID:1>1\n<CERT_UID:1>1\n");
        appendField(out, "CALL", call);
        appendField(out, "DXCC", dxcc);
        appendField(out, "GRIDSQUARE", grid);
        appendField(out, "ITUZ", ituz);
        appendField(out, "CQZ", cqz);
        out.append("<eor>\n");

        String stationSign = cqz + grid + ituz;
        Result result = new Result();
        Signature signer = Signature.getInstance("SHA1withRSA");
        signer.initSign(entry.key);

        for (QSLRecordStr record : records) {
            String callTo = record.getCall() == null ? ""
                    : record.getCall().trim().toUpperCase(Locale.US);
            String band = record.getBand() == null ? ""
                    : record.getBand().trim().toUpperCase(Locale.US);
            String mode = lotwMode(record.getMode());
            String freq = record.getFreq() == null ? "" : record.getFreq().trim();
            String[] dt = splitDateTime(record.getTime_on());
            String qsoDate = formatDate(dt[0]);
            String qsoTime = formatTime(dt[1]);
            if (callTo.isEmpty() || band.isEmpty() || mode.isEmpty()
                    || qsoDate.isEmpty() || qsoTime.isEmpty()) {
                result.skipped.add((callTo.isEmpty() ? "(无呼号)" : callTo)
                        + " " + (qsoDate.isEmpty() ? "(无日期)" : qsoDate));
                continue;
            }

            // 与 TQSL config.xml 中 tCONTACT 2.0 的签名顺序保持一致：
            // BAND, BAND_RX, CALL, FREQ, FREQ_RX, MODE, PROP_MODE, QSO_DATE,
            // QSO_TIME, SAT_NAME
            String signData = (stationSign + band + callTo + freq + mode
                    + qsoDate + qsoTime).toUpperCase(Locale.US);
            signer.update(signData.getBytes(StandardCharsets.UTF_8));
            byte[] sig = signer.sign();
            String sigB64 = wrap64(Base64.encodeToString(sig, Base64.NO_WRAP));

            out.append("\n<Rec_Type:8>tCONTACT\n<STATION_UID:1>1\n");
            appendField(out, "CALL", callTo);
            appendField(out, "BAND", band);
            appendField(out, "MODE", mode);
            appendField(out, "FREQ", freq);
            appendField(out, "QSO_DATE", qsoDate);
            appendField(out, "QSO_TIME", qsoTime);
            out.append('<').append(SIGN_FIELD).append(':').append(sigB64.length())
                    .append(":6>").append(sigB64);
            out.append("<SIGNDATA:").append(signData.length()).append('>')
                    .append(signData).append("\n<eor>\n");
            result.count++;
        }

        if (result.count == 0) {
            throw new Exception("没有可签名的有效日志");
        }

        byte[] text = out.toString().getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GZIPOutputStream gzip = new GZIPOutputStream(bos);
        gzip.write(text);
        gzip.close();
        result.tq8 = bos.toByteArray();
        return result;
    }
}
