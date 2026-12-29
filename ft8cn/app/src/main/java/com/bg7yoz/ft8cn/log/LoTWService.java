package com.bg7yoz.ft8cn.log;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LoTW 上传服务。
 *
 * <p>LoTW 的上传接口 https://lotw.arrl.org/lotw/upload 接受 RFC1867
 * multipart 表单，表单字段名为 upfile，内容为已签名的 .tq8 文件。
 * 上传文件自带签名，不需要登录 LoTW 账号。</p>
 */
public class LoTWService {
    private static final String TAG = "LoTWService";

    public static class UploadResult {
        public boolean accepted;
        public String message = "";
    }

    public static UploadResult upload(byte[] tq8) throws Exception {
        String boundary = "----FT8CNLoTW" + System.currentTimeMillis();
        URL url = new URL(LoTWTq8Signer.LOTW_UPLOAD_URL);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(120000);
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", "FT8CN LoTW Upload");
        conn.setRequestProperty("Content-Type",
                "multipart/form-data; boundary=" + boundary);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        String partHead = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"upfile\"; "
                + "filename=\"ft8cn.tq8\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n";
        body.write(partHead.getBytes(StandardCharsets.UTF_8));
        body.write(tq8);
        String partTail = "\r\n--" + boundary + "--\r\n";
        body.write(partTail.getBytes(StandardCharsets.UTF_8));

        byte[] payload = body.toByteArray();
        conn.setFixedLengthStreamingMode(payload.length);
        OutputStream os = conn.getOutputStream();
        os.write(payload);
        os.flush();
        os.close();

        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300
                ? conn.getInputStream() : conn.getErrorStream();
        String html = readAll(in);
        conn.disconnect();

        UploadResult result = new UploadResult();
        if (html == null) {
            result.message = "HTTP " + code;
            return result;
        }
        Log.d(TAG, "LoTW response: " + html);

        Matcher sm = Pattern.compile(
                "<!--\\s*\\.UPL\\.\\s*([^-]+?)\\s*-->",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        if (sm.find()) {
            String status = sm.group(1).trim().toLowerCase(Locale.US);
            result.accepted = status.contains("accepted");
        }
        Matcher mm = Pattern.compile(
                "<!--\\s*\\.UPLMESSAGE\\.\\s*(.+?)\\s*-->",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        if (mm.find()) {
            result.message = mm.group(1).trim();
        } else {
            result.message = "HTTP " + code;
        }
        return result;
    }

    /**
     * 从 LoTW 拉取 ADIF 日志。
     *
     * @param qslOnly true=只拉取已确认的 QSL；false=拉取已上传的全部 QSO
     */
    public static String downloadAdif(String username, String password,
                                      boolean qslOnly) throws Exception {
        if (username == null || username.trim().isEmpty()
                || password == null || password.isEmpty()) {
            throw new Exception("LoTW 用户名或密码为空");
        }
        String query = "login=" + URLEncoder.encode(username.trim(), "UTF-8")
                + "&password=" + URLEncoder.encode(password, "UTF-8")
                + "&qso_query=1&qso_withown=yes"
                + "&qso_qsl=" + (qslOnly ? "yes" : "no")
                + (qslOnly ? "&qso_qslsince=1970-01-01"
                : "&qso_qsorxsince=1970-01-01");
        URL url = new URL("https://lotw.arrl.org/lotwuser/lotwreport.adi?" + query);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(120000);
        conn.setRequestProperty("User-Agent", "FT8CN LoTW Pull");
        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300
                ? conn.getInputStream() : conn.getErrorStream();
        String body = readAll(in);
        conn.disconnect();
        if (body == null || !body.toLowerCase(Locale.US).contains("<eoh>")) {
            String msg = body == null ? "HTTP " + code
                    : body.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
            if (msg.length() > 300) msg = msg.substring(0, 300);
            throw new Exception(msg.isEmpty() ? "HTTP " + code : msg);
        }
        return body;
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        in.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
