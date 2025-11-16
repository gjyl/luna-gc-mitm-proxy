package com.lunagcm.mitm.kcp;

import com.google.protobuf.InvalidProtocolBufferException;
import com.lunagcm.mitm.proto.DynamicProtoParser;
import com.lunagcm.mitm.crypto.CryptoUtil;
import com.lunagcm.mitm.utils.HexUtils;
import emu.grasscutter.net.proto.PacketHeadOuterClass;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

public class KcpPacketParser {
    private static final Logger LOGGER = LoggerFactory.getLogger(KcpPacketParser.class);

    private static final int MAGIC1 = 0x4567; // 17767 - The ONLY magic number used by LunaGC server
    private static final int MAGIC2 = -30293; // 0x89AB - Server's second magic number

    public static ParsedKcpPacket parse(byte[] data, String source, long convId, KcpSessionData sessionData) {
        // Log raw data for analysis
        LOGGER.debug("[{}] Raw data ({} bytes): {}", source, data.length, HexUtils.bytesToHex(data, 0, Math.min(32, data.length)));

        // Strategy 1: If we have an active session encryption, prioritize session key decryption
        if (sessionData != null && sessionData.encryptionActive && sessionData.sessionXorKey != null) {
            // Verify convId matches to prevent session cross-contamination
            if (isValidSessionForConvId(sessionData, convId, source)) {
                ParsedKcpPacket sessionPacket = trySessionKeyDecryption(data, source, convId, sessionData);
                if (sessionPacket != null) {
                    return sessionPacket;
                }

                // Session key decryption failed - this could indicate session desync
                LOGGER.warn("[{}] Session key decryption failed for convId {}. Possible session desync.", source, convId);
            } else {
                LOGGER.warn("[{}] ConvId mismatch for session decryption. Expected {} for {}, got {}",
                          source,
                          source.equals("CLIENT") ? sessionData.clientConvId : sessionData.proxyToServerConvId,
                          source, convId);
            }
        }

        // Strategy 2: Initial connection or session not active - use DISPATCH_KEY
        ParsedKcpPacket dispatchPacket = tryDispatchKeyDecryption(data, source, convId);
        if (dispatchPacket != null) {
            // If this is GetPlayerTokenReq, mark that session key exchange will follow
            if (dispatchPacket.opcode == 3956) { // GetPlayerTokenReq opcode
                LOGGER.info("[{}] GetPlayerTokenReq detected - session key exchange will follow", source);
            }
            return dispatchPacket;
        }

        // Strategy 3: Fallback decryption methods for edge cases
        return tryFallbackDecryptionMethods(data, source, convId, sessionData);
    }

    /**
     * Verify if the session is valid for the given convId and source
     */
    private static boolean isValidSessionForConvId(KcpSessionData sessionData, long convId, String source) {
        if (source.equals("CLIENT")) {
            return sessionData.clientConvId == convId;
        } else {
            return sessionData.proxyToServerConvId == convId;
        }
    }

    /**
     * Try to decrypt using session key (optimized for active sessions)
     */
    private static ParsedKcpPacket trySessionKeyDecryption(byte[] data, String source, long convId, KcpSessionData sessionData) {
        byte[] sessionDecrypted = data.clone();

        // Debug: Show before/after XOR transformation
        if (data.length >= 8) {
            LOGGER.debug("[{}] SESSION_XOR_KEY decrypt: {} -> {}",
                        source,
                        HexUtils.bytesToHex(data, 0, 8),
                        HexUtils.bytesToHex(sessionDecrypted, 0, 8));
        }

        CryptoUtil.xor(sessionDecrypted, sessionData.sessionXorKey);

        // Debug: Show after XOR
        if (data.length >= 8) {
            LOGGER.debug("[{}] SESSION_XOR_KEY after XOR: {}",
                        source,
                        HexUtils.bytesToHex(sessionDecrypted, 0, 8));
        }

        ParsedKcpPacket sessionPacket = tryParseWithDecryptedData(sessionDecrypted, source, convId, "SESSION_XOR_KEY");
        if (sessionPacket != null) {
            LOGGER.info("[{}] Successfully parsed with session XOR decryption", source);
            return sessionPacket;
        } else {
            LOGGER.debug("[{}] Session XOR decryption failed - Magic number mismatch", source);
            return null;
        }
    }

    /**
     * Try to decrypt using DISPATCH_KEY (optimized for initial connections)
     */
    private static ParsedKcpPacket tryDispatchKeyDecryption(byte[] data, String source, long convId) {
        byte[] dispatchDecrypted = data.clone();
        CryptoUtil.xor(dispatchDecrypted, CryptoUtil.DISPATCH_KEY);

        // Debug first few bytes before and after decryption
        if (data.length >= 8) {
            LOGGER.debug("[{}] DISPATCH_KEY decrypt: {} -> {}",
                        source,
                        HexUtils.bytesToHex(data, 0, 8),
                        HexUtils.bytesToHex(dispatchDecrypted, 0, 8));
        }

        ParsedKcpPacket dispatchPacket = tryParseWithDecryptedData(dispatchDecrypted, source, convId, "DISPATCH_KEY");
        if (dispatchPacket != null) {
            LOGGER.debug("[{}] Successfully parsed with DISPATCH_KEY", source);
            return dispatchPacket;
        }

        return null;
    }

    /**
     * Try fallback decryption methods for edge cases
     */
    private static ParsedKcpPacket tryFallbackDecryptionMethods(byte[] data, String source, long convId, KcpSessionData sessionData) {
        // Strategy 3.1: Try with default ENCRYPT_KEY (might be the correct initial key)
        byte[] defaultDecrypted = data.clone();
        CryptoUtil.xor(defaultDecrypted, CryptoUtil.ENCRYPT_KEY);

        ParsedKcpPacket defaultPacket = tryParseWithDecryptedData(defaultDecrypted, source, convId, "DEFAULT_ENCRYPT_KEY");
        if (defaultPacket != null) {
            LOGGER.debug("[{}] Successfully parsed with default encrypt key", source);
            return defaultPacket;
        }

        // Strategy 3.2: Try without decryption (control packets might be unencrypted)
        ParsedKcpPacket plainPacket = tryParseWithoutDecryption(data, source, convId);
        if (plainPacket != null) {
            LOGGER.debug("[{}] Successfully parsed without decryption", source);
            return plainPacket;
        }

        // Strategy 3.3: If all failed, we might need to wait for session key establishment
        LOGGER.debug("[{}] All decryption methods failed - packet might be encrypted with unknown key", source);

        // If all strategies failed, log detailed failure information
        LOGGER.debug("[{}] All parsing strategies failed - analyzing data pattern...", source);
        analyzeDataPattern(data, source, sessionData);
        return null;
    }

    /**
     * Analyze data pattern to help understand the format
     */
    private static void analyzeDataPattern(byte[] data, String source, KcpSessionData sessionData) {
        if (data.length < 4) {
            LOGGER.debug("[{}] Data too short for analysis: {} bytes", source, data.length);
            return;
        }

        // Show first bytes for manual analysis
        LOGGER.debug("[{}] Data analysis:", source);
        LOGGER.debug("[{}] - First 8 bytes: {}", source, HexUtils.bytesToHex(data, 0, Math.min(8, data.length)));
        LOGGER.debug("[{}] - Data length: {} bytes", source, data.length);

        // Check for common patterns
        if (data.length >= 2) {
            int firstWord = ((data[0] & 0xFF) << 8) | (data[1] & 0xFF);
            LOGGER.debug("[{}] - First word as int: {} (0x{})", source, firstWord, Integer.toHexString(firstWord));

            // Detect specific packet types
            if (firstWord == 35105) { // 0x8921 - Repeated control packet
                LOGGER.debug("[{}] - Pattern detected: KCP control packet (possibly ACK/keepalive)", source);
                LOGGER.debug("[{}] - Suggestion: This might be a KCP-level control packet, not application data", source);
            } else if (firstWord == MAGIC1) { // 0x4567 - Server's actual magic number
                LOGGER.debug("[{}] - Pattern detected: CORRECT magic number {}!", source, firstWord);
            } else if (firstWord == 0x9B87 || firstWord == 0x19DC || firstWord == 0xB5B0 || firstWord == 0xFAEC) {
                LOGGER.debug("[{}] - Pattern detected: Encrypted data (0x{}) - needs proper decryption!", source, Integer.toHexString(firstWord));
                LOGGER.debug("[{}] - Suggestion: Try DISPATCH_KEY or session key decryption", source);
            } else {
                LOGGER.debug("[{}] - Pattern detected: Unknown pattern 0x{}", source, Integer.toHexString(firstWord));
            }
        }

        // Check for potential encryption status
        String encryptionStatus = sessionData != null ?
            (sessionData.encryptionActive ? "ENCRYPTED_SESSION" : "UNENCRYPTED_SESSION") : "NO_SESSION";
        LOGGER.debug("[{}] - Session status: {}", source, encryptionStatus);

        // Additional analysis for problematic patterns
        if (data.length == 19 && data[0] == (byte)0x89 && data[1] == (byte)0x21) {
            LOGGER.debug("[{}] - Identified: 19-byte control packet pattern (89 21 ...)", source);
            LOGGER.debug("[{}] - This appears to be a KCP control packet, not application layer data", source);
        }
    }

    /**
     * Try to parse data as-is (no modifications)
     */
    private static ParsedKcpPacket tryParseAsIs(byte[] data, String source, long convId) {
        return tryParseWithDecryptedData(data, source, convId, "AS_IS");
    }

    /**
     * Try to parse KCP packet without decryption
     */
    private static ParsedKcpPacket tryParseWithoutDecryption(byte[] data, String source, long convId) {
        return tryParseWithDecryptedData(data, source, convId, "NO_DECRYPTION");
    }

    /**
     * Try to parse KCP packet with decrypted data
     */
    private static ParsedKcpPacket tryParseWithDecryptedData(byte[] decryptedData, String source, long convId, String decryptionMethod) {
        ByteBuf buffer = Unpooled.wrappedBuffer(decryptedData);

        try {
            // Log the decrypted data for analysis
            if (!"NO_DECRYPTION".equals(decryptionMethod)) {
                LOGGER.debug("[{}] {} decrypted data ({} bytes): {}", source, decryptionMethod, decryptedData.length, HexUtils.bytesToHex(decryptedData, 0, Math.min(32, decryptedData.length)));
            }

            // Check minimum packet size
            if (buffer.readableBytes() < 12) {
                buffer.release();
                return null;
            }

            int magic1 = buffer.readUnsignedShort();
            if (magic1 != MAGIC1) {
                LOGGER.debug("[{}] {} decryption failed - Magic1: Expected {}, Got {}",
                    source, decryptionMethod, MAGIC1, magic1);
                buffer.release();
                return null;
            }

            // Create parsed packet
            ParsedKcpPacket parsedPacket = new ParsedKcpPacket();
            parsedPacket.source = source;
            parsedPacket.convId = convId;
            parsedPacket.opcode = buffer.readUnsignedShort();
            parsedPacket.headerLength = buffer.readUnsignedShort();
            parsedPacket.payloadLength = buffer.readInt();

            LOGGER.debug("[{}] {} - Magic: {}, Opcode: {}, HeaderLen: {}, PayloadLen: {}",
                source, decryptionMethod, magic1, parsedPacket.opcode, parsedPacket.headerLength, parsedPacket.payloadLength);

            // For now, let's be more lenient with data length validation since we're still figuring out the format
            int remainingBytes = buffer.readableBytes();
            int expectedBytes = parsedPacket.headerLength + parsedPacket.payloadLength + 2; // +2 for magic2

            if (remainingBytes < expectedBytes) {
                LOGGER.debug("[{}] {} - Possible format mismatch: Expected {} bytes, Available {} bytes",
                    source, decryptionMethod, expectedBytes, remainingBytes);

                // Try to parse with what we have
                if (remainingBytes >= 2) {
                    parsedPacket.headerLength = Math.min(parsedPacket.headerLength, remainingBytes - 2);
                    parsedPacket.payloadLength = Math.max(0, remainingBytes - parsedPacket.headerLength - 2);
                } else {
                    buffer.release();
                    return null;
                }
            }

            // Extract header and payload
            parsedPacket.header = new byte[parsedPacket.headerLength];
            if (parsedPacket.headerLength > 0) {
                buffer.readBytes(parsedPacket.header);
            }
            parsedPacket.payload = new byte[parsedPacket.payloadLength];
            if (parsedPacket.payloadLength > 0) {
                buffer.readBytes(parsedPacket.payload);
            }

            // Check magic2 (use proper signed comparison as server does)
            int magic2 = 0;
            if (buffer.readableBytes() >= 2) {
                magic2 = buffer.readShort(); // Use readShort for signed comparison
                if (magic2 != MAGIC2) {
                    LOGGER.debug("[{}] {} - Magic2 check failed for opcode {}: Expected {}, Got {}",
                        source, decryptionMethod, parsedPacket.opcode, MAGIC2, magic2);
                    buffer.release();
                    return null; // Fail on magic2 mismatch as server does
                }
            }

            LOGGER.debug("[{}] {} successfully parsed - Opcode: {} ({} header, {} payload) Magic2: {}",
                source, decryptionMethod, parsedPacket.opcode, parsedPacket.headerLength, parsedPacket.payloadLength, magic2);

            // Parse PacketHead
            try {
                if (parsedPacket.header.length > 0) {
                    parsedPacket.parsedHeader = PacketHeadOuterClass.PacketHead.parseFrom(parsedPacket.header);
                }
            } catch (InvalidProtocolBufferException e) {
                LOGGER.debug("[{}] Failed to parse PacketHead for opcode {}: {}", source, parsedPacket.opcode, e.getMessage());
            }

            // Parse payload using dynamic parser
            if (parsedPacket.payload.length > 0) {
                DynamicProtoParser.ParsedProtoMessage dynamicParsedMessage = DynamicProtoParser.parseMessage(parsedPacket.opcode, parsedPacket.payload);
                parsedPacket.dynamicParsedMessage = dynamicParsedMessage;

                // Keep backward compatibility
                if (dynamicParsedMessage.message instanceof com.google.protobuf.Message) {
                    parsedPacket.parsedPayload = (com.google.protobuf.Message) dynamicParsedMessage.message;
                }
            }

            buffer.release();
            return parsedPacket;

        } catch (Exception e) {
            LOGGER.debug("[{}] Error parsing with {} decryption: {}", source, decryptionMethod, e.getMessage());
            buffer.release();
            return null;
        }
    }

    public static class ParsedKcpPacket {
        public String source;
        public long convId;
        public int opcode;
        public int headerLength;
        public int payloadLength;
        public byte[] header;
        public byte[] payload;
        public PacketHeadOuterClass.PacketHead parsedHeader;
        public com.google.protobuf.Message parsedPayload; // Generic Protobuf Message (legacy)
        public DynamicProtoParser.ParsedProtoMessage dynamicParsedMessage; // New dynamic parsing
        public byte[] rawData; // Original raw packet data

        /**
         * Get the opcode name from dynamic parsing or fallback
         */
        public String getOpcodeName() {
            if (dynamicParsedMessage != null) {
                return dynamicParsedMessage.opcodeName;
            }
            // Fallback to DynamicProtoParser for opcode name mapping
            return DynamicProtoParser.getOpcodeName(opcode);
        }

        /**
         * Get the display string for the parsed message
         */
        public String getDisplayString() {
            if (dynamicParsedMessage != null) {
                return dynamicParsedMessage.getDisplayString();
            }
            if (parsedPayload != null) {
                return parsedPayload.toString();
            }
            return "Raw data";
        }

        /**
         * Check if this packet was successfully parsed
         */
        public boolean isParsedSuccessfully() {
            if (dynamicParsedMessage != null) {
                return dynamicParsedMessage.isParsedSuccessfully();
            }
            return parsedPayload != null;
        }
    }
}
