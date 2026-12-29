package com.bg7yoz.ft8cn.log;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 兼容 Android KeyStore 无法加载的空密码 PKCS#12 证书。
 *
 * <p>Android 的 BouncyCastle PKCS12 实现会拒绝空密码
 * （IllegalArgumentException: password empty），而 TQSL 导出的
 * 呼号证书经常不带密码。这里用标准 JCA 解析 PBES2
 * （PBKDF2 + AES/3DES）并提取私钥和证书。</p>
 */
public class Pkcs12Compat {
    private static final String OID_DATA = "1.2.840.113549.1.7.1";
    private static final String OID_ENCRYPTED_DATA = "1.2.840.113549.1.7.6";
    private static final String OID_KEY_BAG = "1.2.840.113549.1.12.10.1.1";
    private static final String OID_SHROUDED_KEY_BAG = "1.2.840.113549.1.12.10.1.2";
    private static final String OID_CERT_BAG = "1.2.840.113549.1.12.10.1.3";
    private static final String OID_PBES2 = "1.2.840.113549.1.5.13";
    private static final String OID_PBKDF2 = "1.2.840.113549.1.5.12";
    private static final String OID_HMAC_SHA1 = "1.2.840.113549.2.7";
    private static final String OID_HMAC_SHA256 = "1.2.840.113549.2.9";
    private static final String OID_AES128 = "2.16.840.1.101.3.4.1.2";
    private static final String OID_AES192 = "2.16.840.1.101.3.4.1.22";
    private static final String OID_AES256 = "2.16.840.1.101.3.4.1.42";
    private static final String OID_DES_EDE3 = "1.2.840.113549.3.7";

    public static class KeyMaterial {
        public PrivateKey key;
        public X509Certificate cert;
    }

    private static class DerNode {
        byte[] data;
        int start, contentStart, end;
        int tagByte, cls, tag;
        boolean constructed;
        List<DerNode> children;

        byte[] bytes() {
            return Arrays.copyOfRange(data, contentStart, end);
        }

        byte[] full() {
            return Arrays.copyOfRange(data, start, end);
        }
    }

    private static DerNode parseDer(byte[] data, int off, int end) throws Exception {
        if (off + 2 > end) throw new Exception("ASN.1 数据过短");
        int tagByte = data[off] & 0xff;
        DerNode node = new DerNode();
        node.data = data;
        node.tagByte = tagByte;
        node.cls = tagByte >> 6;
        node.constructed = (tagByte & 0x20) != 0;
        node.tag = tagByte & 0x1f;
        int p = off + 1;
        int len = data[p++] & 0xff;
        if ((len & 0x80) != 0) {
            int n = len & 0x7f;
            if (n < 1 || n > 4) throw new Exception("ASN.1 长度格式错误");
            len = 0;
            for (int i = 0; i < n; i++) {
                if (p >= end) throw new Exception("ASN.1 长度越界");
                len = (len << 8) | (data[p++] & 0xff);
            }
        }
        int contentStart = p;
        int nodeEnd = contentStart + len;
        if (nodeEnd < contentStart || nodeEnd > end) throw new Exception("ASN.1 数据越界");
        node.start = off;
        node.contentStart = contentStart;
        node.end = nodeEnd;
        if (node.constructed) {
            node.children = new ArrayList<>();
            int q = contentStart;
            while (q < nodeEnd) {
                DerNode child = parseDer(data, q, nodeEnd);
                node.children.add(child);
                q = child.end;
            }
        }
        return node;
    }

    private static String derOid(DerNode node) throws Exception {
        byte[] b = node.bytes();
        if (b.length == 0) return "";
        StringBuilder sb = new StringBuilder();
        int first = b[0] & 0xff;
        sb.append(first / 40).append('.').append(first % 40);
        long v = 0;
        for (int i = 1; i < b.length; i++) {
            v = (v << 7) | (b[i] & 0x7f);
            if ((b[i] & 0x80) == 0) {
                sb.append('.').append(v);
                v = 0;
            }
        }
        return sb.toString();
    }

    private static int derInt(DerNode node) throws Exception {
        int v = 0;
        for (int i = node.contentStart; i < node.end; i++) {
            v = (v << 8) | (node.data[i] & 0xff);
        }
        return v;
    }

    private static byte[] contentBytes(DerNode node) throws Exception {
        if (!node.constructed) return node.bytes();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        for (DerNode c : node.children) {
            bos.write(contentBytes(c));
        }
        return bos.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /**
     * 空密码也可用的 HMAC，避免 SecretKeySpec 拒绝空 key
     */
    private static byte[] hmac(String prf, byte[] key, byte[] data) throws Exception {
        String digestAlg = "HmacSHA256".equals(prf) ? "SHA-256" : "SHA-1";
        MessageDigest md = MessageDigest.getInstance(digestAlg);
        int blockSize = 64;
        if (key.length > blockSize) key = md.digest(key);
        byte[] k = new byte[blockSize];
        System.arraycopy(key, 0, k, 0, key.length);
        byte[] ipad = new byte[blockSize];
        byte[] opad = new byte[blockSize];
        for (int i = 0; i < blockSize; i++) {
            ipad[i] = (byte) (k[i] ^ 0x36);
            opad[i] = (byte) (k[i] ^ 0x5c);
        }
        md.reset();
        md.update(ipad);
        md.update(data);
        byte[] inner = md.digest();
        md.reset();
        md.update(opad);
        md.update(inner);
        return md.digest();
    }

    private static byte[] pbkdf2(String prf, byte[] password, byte[] salt,
                                 int iterations, int dkLen) throws Exception {
        int hLen = "HmacSHA256".equals(prf) ? 32 : 20;
        int blocks = (dkLen + hLen - 1) / hLen;
        byte[] out = new byte[blocks * hLen];
        for (int bi = 1; bi <= blocks; bi++) {
            byte[] blockIndex = new byte[]{
                    (byte) (bi >>> 24), (byte) (bi >>> 16),
                    (byte) (bi >>> 8), (byte) bi
            };
            byte[] u = hmac(prf, password, concat(salt, blockIndex));
            byte[] t = Arrays.copyOf(u, u.length);
            for (int i = 1; i < iterations; i++) {
                u = hmac(prf, password, u);
                for (int j = 0; j < hLen; j++) t[j] ^= u[j];
            }
            System.arraycopy(t, 0, out, (bi - 1) * hLen, hLen);
        }
        return Arrays.copyOf(out, dkLen);
    }

    private static byte[] pbeDecrypt(DerNode algId, String password, byte[] data) throws Exception {
        String oid = derOid(algId.children.get(0));
        if (!OID_PBES2.equals(oid)) {
            throw new Exception("暂不支持该 PKCS#12 加密算法: " + oid
                    + "，请重新导出无密码或 PBES2 格式的 .p12");
        }
        DerNode params = algId.children.get(1);
        DerNode kdf = params.children.get(0);
        DerNode enc = params.children.get(1);
        if (!OID_PBKDF2.equals(derOid(kdf.children.get(0)))) {
            throw new Exception("不支持的 PKCS#12 KDF");
        }
        DerNode kp = kdf.children.get(1);
        byte[] salt = kp.children.get(0).bytes();
        int iterations = derInt(kp.children.get(1));
        int idx = 2;
        if (idx < kp.children.size() && kp.children.get(idx).tag == 0x02) {
            idx++;
        }
        String prf = "HmacSHA1";
        // AlgorithmIdentifier 是 SEQUENCE，DER 的 tag 数值为 0x10（不含 constructed 位）
        if (idx < kp.children.size() && kp.children.get(idx).tag == 0x10) {
            String prfOid = derOid(kp.children.get(idx).children.get(0));
            if (OID_HMAC_SHA256.equals(prfOid)) prf = "HmacSHA256";
            else if (OID_HMAC_SHA1.equals(prfOid)) prf = "HmacSHA1";
            else throw new Exception("不支持的 PBKDF2 PRF: " + prfOid);
        }

        String encOid = derOid(enc.children.get(0));
        byte[] iv = enc.children.get(1).bytes();
        String cipherAlg;
        String keyAlg;
        int keyLen;
        if (OID_AES128.equals(encOid)) {
            cipherAlg = "AES/CBC/PKCS5Padding";
            keyAlg = "AES";
            keyLen = 16;
        } else if (OID_AES192.equals(encOid)) {
            cipherAlg = "AES/CBC/PKCS5Padding";
            keyAlg = "AES";
            keyLen = 24;
        } else if (OID_AES256.equals(encOid)) {
            cipherAlg = "AES/CBC/PKCS5Padding";
            keyAlg = "AES";
            keyLen = 32;
        } else if (OID_DES_EDE3.equals(encOid)) {
            cipherAlg = "DESede/CBC/PKCS5Padding";
            keyAlg = "DESede";
            keyLen = 24;
        } else {
            throw new Exception("不支持的 PKCS#12 加密算法: " + encOid);
        }

        byte[] pwd = password == null ? new byte[0] : password.getBytes(StandardCharsets.UTF_8);
        byte[] key = pbkdf2(prf, pwd, salt, iterations, keyLen);
        Cipher cipher = Cipher.getInstance(cipherAlg);
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, keyAlg),
                new IvParameterSpec(iv));
        return cipher.doFinal(data);
    }

    private static void handleSafeContents(DerNode sc, String password,
                                           List<byte[]> keys, List<byte[]> certs)
            throws Exception {
        if (sc == null || sc.children == null) return;
        for (DerNode bag : sc.children) {
            if (bag.children == null || bag.children.size() < 2) continue;
            String bagOid = derOid(bag.children.get(0));
            DerNode val = bag.children.get(1).children.get(0);
            if (OID_KEY_BAG.equals(bagOid)) {
                keys.add(val.full());
            } else if (OID_SHROUDED_KEY_BAG.equals(bagOid)) {
                DerNode alg = val.children.get(0);
                byte[] enc = val.children.get(1).bytes();
                keys.add(pbeDecrypt(alg, password, enc));
            } else if (OID_CERT_BAG.equals(bagOid)) {
                DerNode certOctet = val.children.get(1).children.get(0);
                certs.add(certOctet.bytes());
            }
        }
    }

    /**
     * 解析 .p12，支持空密码的 PBES2 证书
     */
    public static KeyMaterial load(byte[] p12, String password) throws Exception {
        DerNode pfx = parseDer(p12, 0, p12.length);
        if (pfx.children == null || pfx.children.size() < 2) {
            throw new Exception("PKCS#12 文件结构错误");
        }
        DerNode authSafeCI = pfx.children.get(1);
        if (!OID_DATA.equals(derOid(authSafeCI.children.get(0)))) {
            throw new Exception("PKCS#12 authSafe 类型错误");
        }
        byte[] authSafeDer = authSafeCI.children.get(1).children.get(0).bytes();
        DerNode authSafe = parseDer(authSafeDer, 0, authSafeDer.length);
        List<byte[]> keys = new ArrayList<>();
        List<byte[]> certs = new ArrayList<>();
        for (DerNode ci : authSafe.children) {
            String type = derOid(ci.children.get(0));
            if (OID_DATA.equals(type)) {
                DerNode octet = ci.children.get(1).children.get(0);
                byte[] scDer = octet.bytes();
                handleSafeContents(parseDer(scDer, 0, scDer.length),
                        password == null ? "" : password, keys, certs);
            } else if (OID_ENCRYPTED_DATA.equals(type)) {
                DerNode ed = ci.children.get(1).children.get(0);
                DerNode eci = ed.children.get(1);
                DerNode alg = eci.children.get(1);
                byte[] enc = contentBytes(eci.children.get(2));
                byte[] dec = pbeDecrypt(alg, password == null ? "" : password, enc);
                handleSafeContents(parseDer(dec, 0, dec.length),
                        password == null ? "" : password, keys, certs);
            }
        }
        if (keys.isEmpty()) throw new Exception("证书文件中没有找到私钥");
        if (certs.isEmpty()) throw new Exception("证书文件中没有找到证书");
        KeyMaterial result = new KeyMaterial();
        result.key = KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(keys.get(0)));
        result.cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certs.get(0)));
        return result;
    }
}
