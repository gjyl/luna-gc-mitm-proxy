package com.lunagcm.mitm.proto;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.lunagcm.mitm.config.ProxyConfig;
import com.lunagcm.mitm.crypto.CryptoUtil;
import emu.grasscutter.net.proto.QueryCurrRegionHttpRspOuterClass.QueryCurrRegionHttpRsp;
import emu.grasscutter.net.proto.QueryRegionListHttpRspOuterClass.QueryRegionListHttpRsp;
import emu.grasscutter.net.proto.RegionInfoOuterClass.RegionInfo;
import emu.grasscutter.net.proto.RegionSimpleInfoOuterClass.RegionSimpleInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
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
            return gson.fromJson(responseStr, com.lunagcm.mitm.http.objects.QueryCurRegionRspJson.class);
        } catch (Exception e) {
            LOGGER.error("Failed to parse QueryCurRegion response", e);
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
     * Modifies QueryCurrRegionHttpRsp to point to MITM proxy instead of original game server
     * @param originalResponse The original QueryCurrRegionHttpRsp
     * @return Modified QueryCurrRegionHttpRsp with MITM addresses
     */
    public static QueryCurrRegionHttpRsp modifyGateServer(QueryCurrRegionHttpRsp originalResponse) {
        try {
            RegionInfo originalRegion = originalResponse.getRegionInfo();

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

            // Modify to point to MITM
            QueryCurrRegionHttpRsp modifiedProtobuf = modifyGateServer(originalProtobuf);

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
        try {
            // Log original response for debugging
            String originalResponseStr = new String(originalResponse, StandardCharsets.UTF_8);
            LOGGER.info("Processing query_region_list response ({} bytes): {}", originalResponse.length, originalResponseStr);

            // Decode Base64 response
            String base64Response = originalResponseStr;
            byte[] protobufBytes = com.lunagcm.mitm.utils.Base64.decode(base64Response);

            // Parse QueryRegionListHttpRsp
            QueryRegionListHttpRsp originalList = QueryRegionListHttpRsp.parseFrom(protobufBytes);

            // Create modified region list
            java.util.List<RegionSimpleInfo> modifiedRegions = new java.util.ArrayList<>();
            boolean modified = false;

            for (RegionSimpleInfo region : originalList.getRegionListList()) {
                String originalDispatchUrl = region.getDispatchUrl();

                // Extract region name and build MITM dispatch URL
                String regionName = region.getName();
                String mitmDispatchUrl = String.format("http://127.0.0.1:%d/query_cur_region/%s",
                                                        ProxyConfig.PROXY_DISPATCH_PORT, regionName);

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

                // Encode back to Base64
                byte[] modifiedProtobufBytes = modifiedList.toByteArray();
                String modifiedBase64 = com.lunagcm.mitm.utils.Base64.encode(modifiedProtobufBytes);

                LOGGER.info("Successfully modified query_region_list response");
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
}