package com.lunagcm.mitm.proto;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.lunagcm.mitm.config.ProxyConfig;
import com.lunagcm.mitm.config.DynamicServerConfig;
import com.lunagcm.mitm.crypto.CryptoUtil;
import com.lunagcm.mitm.utils.UrlExtractor;
import emu.grasscutter.net.proto.QueryCurrRegionHttpRspOuterClass.QueryCurrRegionHttpRsp;
import emu.grasscutter.net.proto.QueryRegionListHttpRspOuterClass.QueryRegionListHttpRsp;
import emu.grasscutter.net.proto.RegionInfoOuterClass.RegionInfo;
import emu.grasscutter.net.proto.RegionSimpleInfoOuterClass.RegionSimpleInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Handler for processing QueryCurRegion protobuf messages
 * Handles decryption, modification, and re-encryption of region data
 */
public class RegionProtoHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(RegionProtoHandler.class);
    private static final Gson gson = new Gson();

    // Pattern to extract key_id from query parameters
    private static final Pattern KEY_ID_PATTERN = Pattern.compile("[?&]key_id=([^&]*)");

    /**
     * Parses a QueryCurRegionRspJson response from raw HTTP response body
     * @param responseBody The raw response body as bytes
     * @return Parsed QueryCurRegionRspJson object, or null if parsing fails
     */
    public static com.lunagcm.mitm.http.objects.QueryCurRegionRspJson parseResponse(byte[] responseBody) {
        try {
            String responseStr = new String(responseBody, StandardCharsets.UTF_8);

            // Check if response is empty or obviously not JSON
            if (responseStr == null || responseStr.trim().isEmpty()) {
                LOGGER.warn("Empty response received");
                return null;
            }

            // Check if response looks like an error message
            if (responseStr.contains("Internal server error") ||
                responseStr.contains("Cannot invoke") ||
                responseStr.contains("Exception") ||
                !responseStr.trim().startsWith("{")) {
                LOGGER.error("Response appears to be an error message: {}", responseStr);
                return null;
            }

            return gson.fromJson(responseStr, com.lunagcm.mitm.http.objects.QueryCurRegionRspJson.class);
        } catch (Exception e) {
            LOGGER.error("Failed to parse QueryCurRegion response", e);
            // Log the actual response content for debugging
            String responseStr = new String(responseBody, StandardCharsets.UTF_8);
            LOGGER.error("Actual response content: {}", responseStr);
            return null;
        }
    }

    /**
     * Extracts key_id from URL query parameters
     * @param url The URL containing query parameters
     * @return The key_id string, or null if not found
     */
    public static String extractKeyId(String url) {
        if (url == null) return null;

        Matcher matcher = KEY_ID_PATTERN.matcher(url);
        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * Extracts region name from URL path
     * @param url The URL containing the region name (e.g., "https://host/query_cur_region/os_usa?...")
     * @return The region name, or null if not found
     */
    public static String extractRegionNameFromUrl(String url) {
        if (url == null) return null;

        // Look for /query_cur_region/ pattern in the URL
        int regionStart = url.indexOf("/query_cur_region/");
        if (regionStart == -1) return null;

        // Extract the part after /query_cur_region/
        int regionNameStart = regionStart + "/query_cur_region/".length();
        int regionNameEnd = url.indexOf('/', regionNameStart);

        if (regionNameEnd == -1) {
            // No trailing slash, look for query parameters or end of string
            regionNameEnd = url.indexOf('?', regionNameStart);
            if (regionNameEnd == -1) {
                regionNameEnd = url.length();
            }
        }

        if (regionNameStart >= regionNameEnd) return null;

        String regionName = url.substring(regionNameStart, regionNameEnd);
        return regionName.trim().isEmpty() ? null : regionName.trim();
    }

    /**
     * 从完整的URL中提取主机部分（包含端口，如果有的话）
     * @param url 完整的URL（例如 "https://os-usa.hoyoverse.com/query_cur_region/os_usa" 或 "https://hk4e-api-os.hoyoverse.com"）
     * @return 主机部分（例如 "os-usa.hoyoverse.com" 或 "hk4e-api-os.hoyoverse.com"），如果提取失败则返回null
     */
    private static String extractHostFromUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return null;
        }

        try {
            // 移除前后空格
            url = url.trim();

            // 确保URL包含协议，如果没有则添加默认的https协议
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                url = "https://" + url;
            }

            java.net.URI uri = new java.net.URI(url);
            String host = uri.getHost();

            if (host != null && !host.isEmpty()) {
                int port = uri.getPort();
                // 如果有非标准端口，也包含在主机信息中
                if (port != -1 && port != 80 && port != 443) {
                    return host + ":" + port;
                }
                return host;
            }

            LOGGER.warn("Failed to extract host from URL: {}", url);
            return null;
        } catch (Exception e) {
            LOGGER.error("Error extracting host from URL: {}", url, e);
            return null;
        }
    }

    /**
     * Modifies QueryCurrRegionHttpRsp to point to MITM proxy instead of original game server
     * @param originalResponse The original QueryCurrRegionHttpRsp
     * @param fallbackRegionName Region name extracted from URL as fallback
     * @return Modified QueryCurrRegionHttpRsp with MITM addresses
     */
    public static QueryCurrRegionHttpRsp modifyGateServer(QueryCurrRegionHttpRsp originalResponse, String fallbackRegionName) {
        try {
            RegionInfo originalRegion = originalResponse.getRegionInfo();

            // Extract and store the original server configuration in DynamicServerConfig
            String originalHost = originalRegion.getGateserverIp();
            int originalPort = originalRegion.getGateserverPort();
            String regionName = originalRegion.getAreaType();

            // Fallback to region name from URL if AreaType is empty
            if ((regionName == null || regionName.isEmpty()) && fallbackRegionName != null && !fallbackRegionName.isEmpty()) {
                regionName = fallbackRegionName;
                LOGGER.debug("Using fallback region name from URL: '{}'", regionName);
            }

            // Only store if we have valid server information
            if (originalHost != null && !originalHost.isEmpty() && originalPort > 0 && regionName != null && !regionName.isEmpty()) {
                DynamicServerConfig dynamicConfig = DynamicServerConfig.getInstance();
                dynamicConfig.updateServerConfig(regionName, originalHost, originalPort);
                LOGGER.info("Stored dynamic server config for region '{}': {}:{}", regionName, originalHost, originalPort);
            } else {
                LOGGER.warn("Invalid server information in region response - host: {}, port: {}, region: {}",
                           originalHost, originalPort, regionName);
            }

            // Create modified RegionInfo pointing to MITM proxy
            RegionInfo modifiedRegion = RegionInfo.newBuilder(originalRegion)
                    .setGateserverIp("127.0.0.1")  // MITM proxy IP
                    .setGateserverPort(ProxyConfig.PROXY_GAME_PORT)  // MITM KCP port
                    .build();

            // Build new response with modified region info
            QueryCurrRegionHttpRsp modifiedResponse = QueryCurrRegionHttpRsp.newBuilder(originalResponse)
                    .setRegionInfo(modifiedRegion)
                    .build();

            LOGGER.info("Modified region info: {}:{} -> {}:{}",
                    originalRegion.getGateserverIp(), originalRegion.getGateserverPort(),
                    modifiedRegion.getGateserverIp(), modifiedRegion.getGateserverPort());

            return modifiedResponse;

        } catch (Exception e) {
            LOGGER.error("Failed to modify gate server address", e);
            return originalResponse;  // Return original if modification fails
        }
    }

    /**
     * Generates JSON response for sending back to client
     * @param queryCurRegionRspJson The response object
     * @return JSON string representation
     */
    public static String generateJsonResponse(com.lunagcm.mitm.http.objects.QueryCurRegionRspJson queryCurRegionRspJson) {
        return gson.toJson(queryCurRegionRspJson);
    }

  
    /**
     * Full process: decrypt, modify, and re-encrypt region response
     * @param originalResponse Original response body bytes
     * @param requestUrl The original request URL (for key_id extraction)
     * @return Modified response JSON string, or null if processing fails
     */
    public static String processRegionResponse(byte[] originalResponse, String requestUrl) {
        try {
            // Parse original response
            com.lunagcm.mitm.http.objects.QueryCurRegionRspJson originalJson = parseResponse(originalResponse);
            if (originalJson == null) {
                LOGGER.error("Failed to parse original response");
                return null;
            }

            // Check if response contains content field
            if (originalJson.content == null || originalJson.content.isEmpty()) {
                LOGGER.error("Response does not contain valid content field: {}", originalJson);
                return null;
            }

            // Extract key_id
            String keyId = extractKeyId(requestUrl);
            if (keyId == null) {
                LOGGER.error("No key_id found in request URL: {}", requestUrl);
                return null;
            }

            // Decrypt region data
            byte[] decryptedRegionData = CryptoUtil.decryptRegionData(originalJson.content, keyId);

            // Parse protobuf
            QueryCurrRegionHttpRsp originalProtobuf = QueryCurrRegionHttpRsp.parseFrom(decryptedRegionData);

            // Extract region name from URL for fallback
            String regionNameFromUrl = extractRegionNameFromUrl(requestUrl);

            // Modify to point to MITM with region name fallback
            QueryCurrRegionHttpRsp modifiedProtobuf = modifyGateServer(originalProtobuf, regionNameFromUrl);

            // Re-encrypt and sign
            com.lunagcm.mitm.http.objects.QueryCurRegionRspJson modifiedJson = CryptoUtil.encryptAndSignRegionData(
                    modifiedProtobuf.toByteArray(), keyId);

            // Generate final JSON response
            return generateJsonResponse(modifiedJson);

        } catch (Exception e) {
            LOGGER.error("Failed to process region response", e);
            return null;
        }
    }

    /**
     * Processes query_region_list response to modify dispatch URLs to point to MITM proxy
     * @param originalResponse Original response body bytes (Base64 encoded QueryRegionListHttpRsp)
     * @return Modified response body bytes (Base64 encoded), or null if processing fails
     */
    public static byte[] processRegionListResponse(byte[] originalResponse) {
        return processRegionListResponse(originalResponse, null);
    }

    /**
     * Processes query_region_list response to modify dispatch URLs to point to MITM proxy
     * @param originalResponse Original response body bytes (Base64 encoded QueryRegionListHttpRsp)
     * @param originalRequestUrl The original request URL to extract original_host from
     * @return Modified response body bytes (Base64 encoded), or null if processing fails
     */
    public static byte[] processRegionListResponse(byte[] originalResponse, String originalRequestUrl) {
        try {
            // Log original response for debugging (show first 100 bytes as hex)
            String hexPreview = bytesToHex(originalResponse, Math.min(100, originalResponse.length));
            LOGGER.info("Processing query_region_list response ({} bytes): {}", originalResponse.length, hexPreview);

            // Try to determine response format and decode appropriately
            byte[] protobufBytes = null;

            // Check if response is gzip compressed (magic bytes: 1f 8b)
            if (originalResponse.length >= 2 &&
                (originalResponse[0] & 0xff) == 0x1f &&
                (originalResponse[1] & 0xff) == 0x8b) {
                LOGGER.info("Response appears to be gzip compressed, decompressing...");
                try {
                    protobufBytes = decompressGzip(originalResponse);
                    if (protobufBytes == null) {
                        LOGGER.error("Gzip decompression returned null data");
                        return originalResponse;
                    }
                    LOGGER.info("Successfully decompressed gzip data from {} to {} bytes", originalResponse.length, protobufBytes.length);
                } catch (Exception e) {
                    LOGGER.error("Failed to decompress gzip data", e);
                    return originalResponse;
                }
            } else {
                // Try to treat the response as Base64 string
                try {
                    String originalResponseStr = new String(originalResponse, StandardCharsets.UTF_8).trim();
                    if (isValidBase64(originalResponseStr)) {
                        LOGGER.debug("Response appears to be Base64 encoded string");
                        protobufBytes = com.lunagcm.mitm.utils.Base64.decode(originalResponseStr);
                    }
                } catch (Exception e) {
                    LOGGER.debug("Failed to decode as Base64 string: {}", e.getMessage());
                }

                // If Base64 decoding failed, try to treat the response as raw protobuf
                if (protobufBytes == null) {
                    LOGGER.debug("Treating response as raw protobuf data");
                    protobufBytes = originalResponse;
                }
            }

            // Parse QueryRegionListHttpRsp
            QueryRegionListHttpRsp originalList = QueryRegionListHttpRsp.parseFrom(protobufBytes);

            // 提取原始主机信息
            String originalHost = null;
            if (ProxyConfig.ENABLE_ORIGINAL_HOST_FORWARDING && originalRequestUrl != null) {
                originalHost = UrlExtractor.extractOriginalHost(originalRequestUrl);
                LOGGER.debug("Extracted original_host from request URL: {}", originalHost);
            }

            // Create modified region list
            java.util.List<RegionSimpleInfo> modifiedRegions = new java.util.ArrayList<>();
            boolean modified = false;

            for (RegionSimpleInfo region : originalList.getRegionListList()) {
                String originalDispatchUrl = region.getDispatchUrl();

                // Extract region name and build MITM dispatch URL
                String regionName = region.getName();
                String mitmDispatchUrl = String.format("http://127.0.0.1:%d/query_cur_region/%s",
                                                        ProxyConfig.PROXY_DISPATCH_PORT, regionName);

                // 如果启用了原始主机转发，从原始dispatch URL中提取主机信息作为original_host
                if (ProxyConfig.ENABLE_ORIGINAL_HOST_FORWARDING) {
                    String regionOriginalHost = extractHostFromUrl(originalDispatchUrl);
                    if (regionOriginalHost != null && !regionOriginalHost.isEmpty()) {
                        mitmDispatchUrl = UrlExtractor.addOriginalHostToUrl(mitmDispatchUrl, regionOriginalHost);
                        LOGGER.debug("Added region-specific original_host '{}' to MITM dispatch URL: {} from original URL: {}",
                                   regionOriginalHost, mitmDispatchUrl, originalDispatchUrl);
                    } else if (originalHost != null && !originalHost.isEmpty()) {
                        // 降级：使用从请求URL提取的original_host
                        mitmDispatchUrl = UrlExtractor.addOriginalHostToUrl(mitmDispatchUrl, originalHost);
                        LOGGER.debug("Added fallback original_host '{}' to MITM dispatch URL: {}", originalHost, mitmDispatchUrl);
                    }
                }

                RegionSimpleInfo modifiedRegion;
                if (!originalDispatchUrl.equals(mitmDispatchUrl)) {
                    // Create modified region info with MITM dispatch URL
                    modifiedRegion = RegionSimpleInfo.newBuilder(region)
                            .setDispatchUrl(mitmDispatchUrl)
                            .build();
                    modified = true;

                    LOGGER.info("Modified region '{}' dispatch URL: {} -> {}",
                               regionName, originalDispatchUrl, mitmDispatchUrl);
                } else {
                    // No change needed
                    modifiedRegion = region;
                }

                modifiedRegions.add(modifiedRegion);
            }

            if (modified) {
                // Build new response with modified dispatch URLs
                QueryRegionListHttpRsp modifiedList = QueryRegionListHttpRsp.newBuilder(originalList)
                        .clearRegionList()
                        .addAllRegionList(modifiedRegions)
                        .build();

                // Return in the same format as the original response
                byte[] modifiedProtobufBytes = modifiedList.toByteArray();

                // Re-encode as Base64 since client expects Base64 encoded data
                String modifiedBase64 = com.lunagcm.mitm.utils.Base64.encode(modifiedProtobufBytes);
                LOGGER.info("Successfully modified query_region_list response (Base64 encoded): {} -> {} bytes",
                           modifiedProtobufBytes.length, modifiedBase64.length());
                return modifiedBase64.getBytes(StandardCharsets.UTF_8);
            } else {
                LOGGER.info("No modifications needed for query_region_list response");
                return originalResponse;
            }

        } catch (Exception e) {
            LOGGER.error("Failed to process query_region_list response", e);
            return originalResponse; // Return original on error
        }
    }

    /**
     * Check if a string is valid Base64
     */
    private static boolean isValidBase64(String str) {
        if (str == null || str.isEmpty()) {
            return false;
        }

        // Remove any whitespace and check if it contains only Base64 characters
        String cleanStr = str.replaceAll("\\s", "");

        // Basic validation: length must be multiple of 4
        if (cleanStr.length() % 4 != 0) {
            return false;
        }

        // Check if it contains only Base64 valid characters
        return cleanStr.matches("^[A-Za-z0-9+/]*={0,2}$");
    }

    /**
     * Convert bytes to hex string for debugging
     */
    private static String bytesToHex(byte[] bytes, int maxLen) {
        StringBuilder sb = new StringBuilder();
        int len = Math.min(bytes.length, maxLen);
        for (int i = 0; i < len; i++) {
            sb.append(String.format("%02x ", bytes[i] & 0xFF));
        }
        if (bytes.length > maxLen) {
            sb.append("...");
        }
        return sb.toString();
    }

    /**
     * Decompress gzip compressed data
     * @param compressedData gzip compressed byte array
     * @return decompressed byte array
     * @throws IOException if decompression fails
     */
    private static byte[] decompressGzip(byte[] compressedData) throws IOException {
        LOGGER.debug("Starting gzip decompression for {} bytes", compressedData.length);

        try (ByteArrayInputStream bis = new ByteArrayInputStream(compressedData);
             GZIPInputStream gis = new GZIPInputStream(bis);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {

            byte[] buffer = new byte[8192];
            int len;
            int totalRead = 0;

            while ((len = gis.read(buffer)) != -1) {
                bos.write(buffer, 0, len);
                totalRead += len;
                LOGGER.debug("Read {} bytes from gzip stream", len);
            }

            byte[] result = bos.toByteArray();
            LOGGER.info("Successfully decompressed {} bytes to {} bytes (total read: {})",
                       compressedData.length, result.length, totalRead);

            // Validate the result - check if it's Base64 encoded or raw protobuf
            String resultStr = new String(result, StandardCharsets.UTF_8).trim();
            LOGGER.debug("Decompressed data preview (first 100 chars): {}",
                       resultStr.length() > 100 ? resultStr.substring(0, 100) : resultStr);

            // Check if the decompressed data is Base64 encoded
            if (isValidBase64(resultStr)) {
                LOGGER.info("Decompressed data is Base64 encoded, decoding...");
                try {
                    result = com.lunagcm.mitm.utils.Base64.decode(resultStr);
                    LOGGER.info("Successfully decoded Base64 data from {} to {} bytes", resultStr.length(), result.length);
                } catch (Exception e) {
                    LOGGER.error("Failed to decode Base64 data from decompressed content", e);
                    throw new IOException("Failed to decode Base64 data from decompressed content", e);
                }
            } else {
                LOGGER.info("Decompressed data appears to be raw protobuf");
            }

            return result;
        } catch (IOException e) {
            LOGGER.error("IO exception during gzip decompression", e);
            throw e;
        } catch (Exception e) {
            LOGGER.error("Unexpected exception during gzip decompression", e);
            throw new IOException("Failed to decompress gzip data", e);
        }
    }
}