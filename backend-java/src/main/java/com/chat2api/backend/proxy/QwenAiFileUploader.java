package com.chat2api.backend.proxy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class QwenAiFileUploader {
    private static final Logger log = LoggerFactory.getLogger(QwenAiFileUploader.class);
    private static final Pattern DATA_URI_PATTERN = Pattern.compile("^data:(image/\\w+);base64,(.+)$", Pattern.CASE_INSENSITIVE);
    private static final String GET_STS_TOKEN_URL = QwenAiProtocol.BASE_URL + "/api/v2/files/getstsToken";
    private static final int MULTIPART_THRESHOLD = 2 * 1024 * 1024; // 2MB — above this, use multipart upload
    private static final int PART_SIZE = 1024 * 1024; // 1MB per part
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    QwenAiFileUploader(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(30_000);
        factory.setReadTimeout(60_000);
        this.restTemplate = new RestTemplate(factory);
    }

    record StsToken(String fileId, String filePath, String fileUrl, String bucketName, String region,
                    String endpoint, String accessKeyId, String accessKeySecret, String securityToken) {}

    static boolean isDataUri(String url) {
        return url != null && url.toLowerCase().startsWith("data:");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> resolveImages(Map<String, Object> request, String authCookie) throws Exception {
        Object messagesObj = request.get("messages");
        if (!(messagesObj instanceof List<?>)) return request;

        List<Map<String, Object>> uploadedFiles = new ArrayList<>();
        List<Map<String, Object>> messages = new ArrayList<>();
        for (Object msgObj : (List<?>) messagesObj) {
            if (!(msgObj instanceof Map<?, ?> raw)) {
                messages.add((Map<String, Object>) msgObj);
                continue;
            }
            Map<String, Object> msg = new LinkedHashMap<>();
            raw.forEach((k, v) -> msg.put(String.valueOf(k), v));

            Object contentObj = msg.get("content");
            if (contentObj instanceof List<?> parts) {
                List<Object> resolvedParts = new ArrayList<>();
                for (int idx = 0; idx < parts.size(); idx++) {
                    Object partObj = parts.get(idx);
                    if (!(partObj instanceof Map<?, ?> rawPart)) {
                        resolvedParts.add(partObj);
                        continue;
                    }
                    Map<String, Object> part = new LinkedHashMap<>();
                    rawPart.forEach((k, v) -> part.put(String.valueOf(k), v));

                    if ("image_url".equals(String.valueOf(part.get("type")))) {
                        Object imageUrlObj = part.get("image_url");
                        String imageUrl = "";
                        if (imageUrlObj instanceof Map<?, ?> iuMap) {
                            Object urlObj = iuMap.get("url");
                            imageUrl = urlObj != null ? String.valueOf(urlObj) : "";
                        } else if (imageUrlObj != null) {
                            imageUrl = String.valueOf(imageUrlObj);
                        }
                        if (isDataUri(imageUrl)) {
                            Map<String, Object> fileMeta = uploadAndBuildMeta(imageUrl, authCookie, idx);
                            uploadedFiles.add(fileMeta);
                            Map<String, String> newImageUrl = new LinkedHashMap<>();
                            newImageUrl.put("url", (String) fileMeta.get("url"));
                            part.put("image_url", newImageUrl);
                        }
                    }
                    resolvedParts.add(part);
                }
                msg.put("content", resolvedParts);
            }
            messages.add(msg);
        }
        Map<String, Object> resolved = new LinkedHashMap<>(request);
        resolved.put("messages", messages);
        if (!uploadedFiles.isEmpty()) {
            resolved.put("_uploadedFiles", uploadedFiles);
        }
        return resolved;
    }

    private Map<String, Object> uploadAndBuildMeta(String dataUri, String authCookie, int index) throws Exception {
        Matcher m = DATA_URI_PATTERN.matcher(dataUri);
        if (!m.matches()) {
            throw new IllegalArgumentException("Invalid data URI format");
        }
        String mimeType = m.group(1);
        byte[] bytes = Base64.getDecoder().decode(m.group(2));
        String ext = mimeType.contains("png") ? "png" : mimeType.contains("gif") ? "gif" : mimeType.contains("webp") ? "webp" : "jpg";
        String filename = "image_" + index + "_" + System.currentTimeMillis() + "." + ext;

        // Step 1: get STS token
        StsToken sts = getStsToken(filename, bytes.length, authCookie);

        // Step 2: upload to OSS — use multipart for files > 2MB
        if (bytes.length > MULTIPART_THRESHOLD) {
            multipartUpload(sts, bytes, mimeType);
        } else {
            directUpload(sts, bytes, mimeType);
        }

        // Step 3: build file metadata matching Qwen frontend format
        long now = System.currentTimeMillis();
        String fileId = sts.fileId();
        String uploadTaskId = UUID.randomUUID().toString();
        Map<String, Object> fileMeta = new LinkedHashMap<>();
        fileMeta.put("type", "image");
        fileMeta.put("id", fileId);
        fileMeta.put("url", sts.fileUrl());
        fileMeta.put("name", filename);
        fileMeta.put("collection_name", "");
        fileMeta.put("progress", 100);
        fileMeta.put("status", "uploaded");
        fileMeta.put("greenNet", "success");
        fileMeta.put("size", bytes.length);
        fileMeta.put("error", "");
        fileMeta.put("itemId", UUID.randomUUID().toString());
        fileMeta.put("file_type", mimeType);
        fileMeta.put("showType", "image");
        fileMeta.put("file_class", "vision");
        fileMeta.put("uploadTaskId", uploadTaskId);
        // nested file object (frontend includes this)
        Map<String, Object> nestedFile = new LinkedHashMap<>();
        nestedFile.put("created_at", now);
        nestedFile.put("data", Map.of());
        nestedFile.put("filename", filename);
        nestedFile.put("hash", null);
        nestedFile.put("id", fileId);
        nestedFile.put("user_id", "");
        Map<String, Object> nestedMeta = new LinkedHashMap<>();
        nestedMeta.put("name", filename);
        nestedMeta.put("size", bytes.length);
        nestedMeta.put("content_type", mimeType);
        nestedFile.put("meta", nestedMeta);
        nestedFile.put("update_at", now);
        nestedFile.put("lastModified", now);
        nestedFile.put("name", filename);
        nestedFile.put("webkitRelativePath", "");
        nestedFile.put("size", bytes.length);
        nestedFile.put("type", mimeType);
        fileMeta.put("file", nestedFile);
        return fileMeta;
    }

    private StsToken getStsToken(String filename, int size, String authCookie) throws Exception {
        byte[] stsJson = objectMapper.writeValueAsBytes(Map.of(
                "filename", filename,
                "filesize", String.valueOf(size),
                "filetype", "image"
        ));
        byte[] stsResp = restTemplate.execute(
                java.net.URI.create(GET_STS_TOKEN_URL),
                HttpMethod.POST,
                req -> {
                    req.getHeaders().putAll(protocolHeaders(authCookie));
                    req.getBody().write(stsJson);
                },
                resp -> {
                    if (!resp.getStatusCode().is2xxSuccessful()) {
                        throw new IllegalStateException("getstsToken failed: HTTP " + resp.getStatusCode().value());
                    }
                    return resp.getBody().readAllBytes();
                }
        );
        Map<String, Object> stsData = objectMapper.readValue(stsResp, new TypeReference<>() {});
        if (Boolean.FALSE.equals(stsData.get("success"))) {
            throw new IllegalStateException("getstsToken API error: " + stsData);
        }
        Object dataObj = stsData.get("data");
        if (!(dataObj instanceof Map<?, ?> data)) {
            throw new IllegalStateException("getstsToken missing data field");
        }
        String regionRaw = string(data.get("region"));
        return new StsToken(
                string(data.get("file_id")),
                string(data.get("file_path")),
                string(data.get("file_url")),
                string(data.get("bucketname")),
                regionRaw.startsWith("oss-") ? regionRaw.substring(4) : regionRaw,
                string(data.get("endpoint")),
                string(data.get("access_key_id")),
                string(data.get("access_key_secret")),
                string(data.get("security_token"))
        );
    }

    private void directUpload(StsToken sts, byte[] bytes, String mimeType) throws Exception {
        // OSS accelerated endpoint rewrites path to include bucket,
        // so canonical path must be /{bucket}/{filePath}
        String objectPath = "/" + sts.bucketName() + "/" + sts.filePath();
        String ossUrl = "https://" + sts.bucketName() + "." + sts.endpoint() + "/" + sts.filePath();
        log.info("OSS upload: url={} canonicalPath={}", ossUrl, objectPath);
        String dateStr = ZonedDateTime.now(ZoneOffset.UTC).format(DATE_FMT);
        String dateOnly = dateStr.substring(0, 8);
        String credentialScope = dateOnly + "/" + sts.region() + "/oss/aliyun_v4_request";

        String canonicalHeaders = "content-type:" + mimeType + "\n"
                + "x-oss-content-sha256:UNSIGNED-PAYLOAD\n"
                + "x-oss-date:" + dateStr + "\n"
                + "x-oss-security-token:" + sts.securityToken() + "\n";
        String signedHeaders = "content-type;x-oss-content-sha256;x-oss-date;x-oss-security-token";

        String canonicalRequest = "PUT\n" + objectPath + "\n\n" + canonicalHeaders + "\n" + signedHeaders + "\nUNSIGNED-PAYLOAD";
        String authorization = signRequest(canonicalRequest, dateStr, credentialScope, sts, signedHeaders);

        HttpURLConnection conn = (HttpURLConnection) new URL(ossUrl).openConnection();
        conn.setRequestMethod("PUT");
        conn.setDoOutput(true);
        conn.setFixedLengthStreamingMode(bytes.length);
        conn.setRequestProperty("Content-Type", mimeType);
        conn.setRequestProperty("Accept", "*/*");
        conn.setRequestProperty("authorization", authorization);
        conn.setRequestProperty("x-oss-content-sha256", "UNSIGNED-PAYLOAD");
        conn.setRequestProperty("x-oss-date", dateStr);
        conn.setRequestProperty("x-oss-security-token", sts.securityToken());

        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            byte[] errBody = conn.getErrorStream() != null ? conn.getErrorStream().readAllBytes() : new byte[0];
            throw new IllegalStateException("OSS direct upload failed: HTTP " + code + " " + new String(errBody));
        }
    }

    private void multipartUpload(StsToken sts, byte[] bytes, String mimeType) throws Exception {
        // OSS accelerated endpoint rewrites path to include bucket
        String objectPath = "/" + sts.bucketName() + "/" + sts.filePath();
        String ossBaseUrl = "https://" + sts.bucketName() + "." + sts.endpoint() + "/" + sts.filePath();
        log.info("OSS multipart: url={} canonicalPath={}", ossBaseUrl, objectPath);

        // Initiate multipart upload — use "?uploads" (no "=") to match what Java URL sends
        String initiateUrl = ossBaseUrl + "?uploads";
        String dateStr = ZonedDateTime.now(ZoneOffset.UTC).format(DATE_FMT);
        String dateOnly = dateStr.substring(0, 8);
        String credentialScope = dateOnly + "/" + sts.region() + "/oss/aliyun_v4_request";

        String canonicalHeaders = "content-type:" + mimeType + "\n"
                + "x-oss-content-sha256:UNSIGNED-PAYLOAD\n"
                + "x-oss-date:" + dateStr + "\n"
                + "x-oss-security-token:" + sts.securityToken() + "\n";
        String signedHeaders = "content-type;x-oss-content-sha256;x-oss-date;x-oss-security-token";

        // Initiate
        String initiateCanonical = "POST\n" + objectPath + "\nuploads\n" + canonicalHeaders + "\n" + signedHeaders + "\nUNSIGNED-PAYLOAD";
        String initiateAuth = signRequest(initiateCanonical, dateStr, credentialScope, sts, signedHeaders);

        HttpURLConnection initConn = (HttpURLConnection) new URL(initiateUrl).openConnection();
        initConn.setRequestMethod("POST");
        initConn.setDoOutput(true);
        initConn.setFixedLengthStreamingMode(0);
        initConn.setRequestProperty("Content-Type", mimeType);
        initConn.setRequestProperty("Accept", "*/*");
        initConn.setRequestProperty("authorization", initiateAuth);
        initConn.setRequestProperty("x-oss-content-sha256", "UNSIGNED-PAYLOAD");
        initConn.setRequestProperty("x-oss-date", dateStr);
        initConn.setRequestProperty("x-oss-security-token", sts.securityToken());
        try (OutputStream os = initConn.getOutputStream()) {
            os.write(new byte[0]);
        }
        int initCode = initConn.getResponseCode();
        if (initCode < 200 || initCode >= 300) {
            byte[] errBody = initConn.getErrorStream() != null ? initConn.getErrorStream().readAllBytes() : new byte[0];
            throw new IllegalStateException("Multipart initiate failed: HTTP " + initCode + " " + new String(errBody));
        }
        String initResp = new String(initConn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        String uploadId = extractXmlTag(initResp, "UploadId");
        if (uploadId.isBlank()) {
            throw new IllegalStateException("Multipart initiate: no UploadId in response");
        }

        // Upload parts
        int numParts = (bytes.length + PART_SIZE - 1) / PART_SIZE;
        List<Map<String, String>> parts = new ArrayList<>();
        for (int i = 0; i < numParts; i++) {
            int partNum = i + 1;
            int offset = i * PART_SIZE;
            int len = Math.min(PART_SIZE, bytes.length - offset);
            String partUrl = ossBaseUrl + "?partNumber=" + partNum + "&uploadId=" + uploadId;
            String partDateStr = ZonedDateTime.now(ZoneOffset.UTC).format(DATE_FMT);
            String partDateOnly = partDateStr.substring(0, 8);
            String partScope = partDateOnly + "/" + sts.region() + "/oss/aliyun_v4_request";

            String partCanonicalHeaders = "content-type:" + mimeType + "\n"
                    + "x-oss-content-sha256:UNSIGNED-PAYLOAD\n"
                    + "x-oss-date:" + partDateStr + "\n"
                    + "x-oss-security-token:" + sts.securityToken() + "\n";
            String partSignedHeaders = "content-type;x-oss-content-sha256;x-oss-date;x-oss-security-token";

            String queryString = "partNumber=" + partNum + "&uploadId=" + uploadId;
            String partCanonical = "PUT\n" + objectPath + "\n" + queryString + "\n" + partCanonicalHeaders + "\n" + partSignedHeaders + "\nUNSIGNED-PAYLOAD";
            String partAuth = signRequest(partCanonical, partDateStr, partScope, sts, partSignedHeaders);

            int retries = 3;
            Exception lastEx = null;
            for (int r = 0; r < retries; r++) {
                try {
                    HttpURLConnection partConn = (HttpURLConnection) new URL(partUrl).openConnection();
                    partConn.setRequestMethod("PUT");
                    partConn.setDoOutput(true);
                    partConn.setFixedLengthStreamingMode(len);
                    partConn.setRequestProperty("Content-Type", mimeType);
                    partConn.setRequestProperty("Accept", "*/*");
                    partConn.setRequestProperty("authorization", partAuth);
                    partConn.setRequestProperty("x-oss-content-sha256", "UNSIGNED-PAYLOAD");
                    partConn.setRequestProperty("x-oss-date", partDateStr);
                    partConn.setRequestProperty("x-oss-security-token", sts.securityToken());

                    try (OutputStream os = partConn.getOutputStream()) {
                        os.write(bytes, offset, len);
                    }
                    int partCode = partConn.getResponseCode();
                    if (partCode < 200 || partCode >= 300) {
                        byte[] errBody = partConn.getErrorStream() != null ? partConn.getErrorStream().readAllBytes() : new byte[0];
                        throw new IllegalStateException("Part " + partNum + " failed: HTTP " + partCode + " " + new String(errBody));
                    }
                    String etag = partConn.getHeaderField("ETag");
                    if (etag == null) etag = "";
                    parts.add(Map.of("PartNumber", String.valueOf(partNum), "ETag", etag));
                    break;
                } catch (Exception e) {
                    lastEx = e;
                    if (r < retries - 1) Thread.sleep(1000L * (r + 1));
                }
            }
            if (lastEx != null && parts.size() <= i) {
                throw new IllegalStateException("Part " + partNum + " upload failed after retries: " + lastEx.getMessage());
            }
        }

        // Complete multipart upload
        String completeUrl = ossBaseUrl + "?uploadId=" + uploadId;
        String completeDateStr = ZonedDateTime.now(ZoneOffset.UTC).format(DATE_FMT);
        String completeDateOnly = completeDateStr.substring(0, 8);
        String completeScope = completeDateOnly + "/" + sts.region() + "/oss/aliyun_v4_request";

        StringBuilder completeXml = new StringBuilder("<CompleteMultipartUpload>");
        for (Map<String, String> part : parts) {
            completeXml.append("<Part><PartNumber>").append(part.get("PartNumber"))
                    .append("</PartNumber><ETag>").append(part.get("ETag")).append("</ETag></Part>");
        }
        completeXml.append("</CompleteMultipartUpload>");
        byte[] completeBytes = completeXml.toString().getBytes(StandardCharsets.UTF_8);

        String completeCanonicalHeaders = "content-type:application/xml\n"
                + "x-oss-content-sha256:UNSIGNED-PAYLOAD\n"
                + "x-oss-date:" + completeDateStr + "\n"
                + "x-oss-security-token:" + sts.securityToken() + "\n";
        String completeSignedHeaders = "content-type;x-oss-content-sha256;x-oss-date;x-oss-security-token";

        String completeQuery = "uploadId=" + uploadId;
        String completeCanonical = "POST\n" + objectPath + "\n" + completeQuery + "\n" + completeCanonicalHeaders + "\n" + completeSignedHeaders + "\nUNSIGNED-PAYLOAD";
        String completeAuth = signRequest(completeCanonical, completeDateStr, completeScope, sts, completeSignedHeaders);

        HttpURLConnection completeConn = (HttpURLConnection) new URL(completeUrl).openConnection();
        completeConn.setRequestMethod("POST");
        completeConn.setDoOutput(true);
        completeConn.setFixedLengthStreamingMode(completeBytes.length);
        completeConn.setRequestProperty("Content-Type", "application/xml");
        completeConn.setRequestProperty("Accept", "*/*");
        completeConn.setRequestProperty("authorization", completeAuth);
        completeConn.setRequestProperty("x-oss-content-sha256", "UNSIGNED-PAYLOAD");
        completeConn.setRequestProperty("x-oss-date", completeDateStr);
        completeConn.setRequestProperty("x-oss-security-token", sts.securityToken());

        try (OutputStream os = completeConn.getOutputStream()) {
            os.write(completeBytes);
        }
        int completeCode = completeConn.getResponseCode();
        if (completeCode < 200 || completeCode >= 300) {
            byte[] errBody = completeConn.getErrorStream() != null ? completeConn.getErrorStream().readAllBytes() : new byte[0];
            throw new IllegalStateException("Multipart complete failed: HTTP " + completeCode + " " + new String(errBody));
        }
    }

    private String signRequest(String canonicalRequest, String dateStr, String credentialScope,
                               StsToken sts, String signedHeaders) throws Exception {
        String hashedCanonical = sha256Hex(canonicalRequest);
        String stringToSign = "OSS4-HMAC-SHA256\n" + dateStr + "\n" + credentialScope + "\n" + hashedCanonical;

        String dateOnly = dateStr.substring(0, 8);
        byte[] signingKey = hmacSha256("aliyun_v4" + sts.accessKeySecret(), dateOnly);
        signingKey = hmacSha256(signingKey, sts.region());
        signingKey = hmacSha256(signingKey, "oss");
        signingKey = hmacSha256(signingKey, "aliyun_v4_request");

        String signature = bytesToHex(hmacSha256Raw(signingKey, stringToSign));
        return "OSS4-HMAC-SHA256 Credential=" + sts.accessKeyId() + "/" + credentialScope
                + ",AdditionalHeaders=" + signedHeaders
                + ",Signature=" + signature;
    }

    private String extractXmlTag(String xml, String tagName) {
        String open = "<" + tagName + ">";
        String close = "</" + tagName + ">";
        int start = xml.indexOf(open);
        int end = xml.indexOf(close);
        if (start >= 0 && end > start) {
            return xml.substring(start + open.length(), end).trim();
        }
        return "";
    }

    private org.springframework.http.HttpHeaders protocolHeaders(String authCookie) {
        var headers = new org.springframework.http.HttpHeaders();
        headers.set("Accept", "application/json, text/plain, */*");
        headers.set("Accept-Language", "zh-CN,zh;q=0.9");
        headers.set("Content-Type", "application/json");
        headers.set("Origin", QwenAiProtocol.BASE_URL);
        headers.set("Referer", QwenAiProtocol.BASE_URL + "/");
        headers.set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        headers.set("source", "web");
        headers.set("bx-v", "2.5.36");
        headers.set("Cookie", authCookie);
        headers.set("X-Request-Id", UUID.randomUUID().toString());
        return headers;
    }

    private String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    // --- OSS V4 HMAC-SHA256 helpers ---

    private static String sha256Hex(String input) throws NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
        return bytesToHex(hash);
    }

    private static byte[] hmacSha256(String key, String data) throws NoSuchAlgorithmException, InvalidKeyException {
        return hmacSha256Raw(key.getBytes(StandardCharsets.UTF_8), data.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmacSha256(byte[] key, String data) throws NoSuchAlgorithmException, InvalidKeyException {
        return hmacSha256Raw(key, data.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmacSha256Raw(byte[] key, String data) throws NoSuchAlgorithmException, InvalidKeyException {
        return hmacSha256Raw(key, data.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmacSha256Raw(byte[] key, byte[] data) throws NoSuchAlgorithmException, InvalidKeyException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static String bytesToHex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
