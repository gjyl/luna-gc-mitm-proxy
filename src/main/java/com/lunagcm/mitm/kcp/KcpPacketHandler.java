package com.lunagcm.mitm.kcp;

import com.google.protobuf.GeneratedMessageV3;
import com.google.protobuf.InvalidProtocolBufferException;
import com.lunagcm.mitm.crypto.CryptoUtil;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.packet.PacketOpcodesUtils;
import emu.grasscutter.net.proto.GetPlayerTokenReqOuterClass;
import emu.grasscutter.net.proto.GetPlayerTokenRspOuterClass;
import emu.grasscutter.net.proto.PacketHeadOuterClass;
import com.lunagcm.mitm.utils.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;

public class KcpPacketHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(KcpPacketHandler.class);

    public void handleClientPacket(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        // Use dynamic parsing for better opcode detection
        String opcodeName = packet.getOpcodeName();
        boolean isLoop = PacketOpcodesUtils.LOOP_PACKETS.contains(packet.opcode);

        // Enhanced logging with dynamic opcode name and loop packet detection
        // Only log non-loop packets at INFO level to reduce noise
        if (!isLoop) {
            LOGGER.info("[Client -> Proxy] ConvId: {} Opcode: {} ({}) [{}]",
                    packet.convId,
                    packet.opcode,
                    opcodeName,
                    packet.isParsedSuccessfully() ? "PARSED" : "RAW");
        }

        logPacketDetailsWithDynamicParsing(packet, "CLIENT");

        LOGGER.info("[CLIENT] Processing opcode {} for convId {}", packet.opcode, sessionData.clientConvId);
        switch (packet.opcode) {
            case 3956: // GetPlayerTokenReq (6.1.0 opcode)
                LOGGER.info("[CLIENT] Detected GetPlayerTokenReq - calling handleGetPlayerTokenReq");
                handleGetPlayerTokenReq(packet, sessionData);
                break;
            case 24917: // PlayerLoginReq
                handlePlayerLoginReq(packet, sessionData);
                break;
            case 6496: // EnterSceneDoneReq
                handleEnterSceneDoneReq(packet, sessionData);
                break;
            case 26028: // SceneInitFinishReq
                handleSceneInitFinishReq(packet, sessionData);
                break;
            case 25204: // EnterSceneReadyReq
                handleEnterSceneReadyReq(packet, sessionData);
                break;
            case 5781: // PingReq
                handlePingReq(packet, sessionData);
                break;
            // Add more client-specific handlers if needed
            default:
                break;
        }
    }

    public void handleServerPacket(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        // Use dynamic parsing for better opcode detection
        String opcodeName = packet.getOpcodeName();
        boolean isLoop = PacketOpcodesUtils.LOOP_PACKETS.contains(packet.opcode);

        // Enhanced logging with dynamic opcode name and loop packet detection
        // Only log non-loop packets at INFO level to reduce noise
        if (!isLoop) {
            LOGGER.info("[Proxy -> Server] ConvId: {} Opcode: {} ({}) [{}]",
                    packet.convId,
                    packet.opcode,
                    opcodeName,
                    packet.isParsedSuccessfully() ? "PARSED" : "RAW");
        }

        logPacketDetailsWithDynamicParsing(packet, "SERVER");

        LOGGER.info("[SERVER] Processing opcode {} for convId {}", packet.opcode, sessionData.proxyToServerConvId);
        switch (packet.opcode) {
            case 22487: // GetPlayerTokenRsp (6.1.0 opcode)
                LOGGER.info("[SERVER] Detected GetPlayerTokenRsp - calling handleGetPlayerTokenRsp");
                handleGetPlayerTokenRsp(packet, sessionData);
                break;
            case 5657: // PlayerLoginRsp
                handlePlayerLoginRsp(packet, sessionData);
                break;
            case 29310: // EnterSceneDoneRsp
                handleEnterSceneDoneRsp(packet, sessionData);
                break;
            case 27061: // SceneInitFinishRsp
                handleSceneInitFinishRsp(packet, sessionData);
                break;
            case 5211: // EnterSceneReadyRsp
                handleEnterSceneReadyRsp(packet, sessionData);
                break;
            case 20923: // PingRsp
                handlePingRsp(packet, sessionData);
                break;
            case 8060: // ServerTimeNotify
                handleServerTimeNotify(packet, sessionData);
                break;
            // Add more server-specific handlers if needed
            default:
                break;
        }
    }

    private void handleGetPlayerTokenReq(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("!!! KCP KEY EXCHANGE (Client -> Proxy) !!! GetPlayerTokenReq handler called");
        LOGGER.info("!!! KCP KEY EXCHANGE !!! packet.parsedPayload: {}", packet.parsedPayload != null ? packet.parsedPayload.getClass().getSimpleName() : "null");
        LOGGER.info("!!! KCP KEY EXCHANGE !!! packet.dynamicParsedMessage: {}", packet.dynamicParsedMessage != null ? "present" : "null");

        if (packet.parsedPayload instanceof GetPlayerTokenReqOuterClass.GetPlayerTokenReq req) {
            try {
                LOGGER.info("!!! KCP KEY EXCHANGE (Client -> Proxy) !!! Starting GetPlayerTokenReq processing");
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Request KeyId: {}", req.getKeyId());
                LOGGER.info("!!! KCP KEY EXCHANGE !!! ClientRandKey (encrypted): {}", req.getClientRandKey());

                // Client sends its seed encrypted with server's signing public key.
                // Proxy can decrypt it using server's signing private key (CUR_SIGNING_KEY).
                long clientSeed = CryptoUtil.decryptClientRandKey(req.getClientRandKey());
                sessionData.clientSeed = clientSeed;
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Successfully decrypted clientSeed: {}", clientSeed);
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Client KeyId: {}", req.getKeyId());
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Client seed stored in session data for ConvId: {}", sessionData.clientConvId);
            } catch (Exception e) {
                LOGGER.error("Failed to decrypt clientRandKey: {}", e.getMessage(), e);
            }
        } else {
            // Try manual parsing as fallback
            LOGGER.warn("!!! KCP KEY EXCHANGE !!! GetPlayerTokenReq not parsed correctly, trying manual parsing");
            try {
                if (packet.payload != null && packet.payload.length > 0) {
                    GetPlayerTokenReqOuterClass.GetPlayerTokenReq req = GetPlayerTokenReqOuterClass.GetPlayerTokenReq.parseFrom(packet.payload);
                    LOGGER.info("!!! KCP KEY EXCHANGE !!! Manual parsing successful! KeyId: {}", req.getKeyId());

                    // Store the manually parsed payload
                    packet.parsedPayload = req;

                    // Recursively call the handler
                    handleGetPlayerTokenReq(packet, sessionData);
                }
            } catch (Exception e) {
                LOGGER.error("!!! KCP KEY EXCHANGE !!! Manual parsing failed: {}", e.getMessage(), e);
            }
        }
    }

    private void handleGetPlayerTokenRsp(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("!!! KCP KEY EXCHANGE (Proxy -> Client) !!! GetPlayerTokenRsp handler called");
        LOGGER.info("!!! KCP KEY EXCHANGE !!! packet.parsedPayload: {}", packet.parsedPayload != null ? packet.parsedPayload.getClass().getSimpleName() : "null");
        LOGGER.info("!!! KCP KEY EXCHANGE !!! packet.dynamicParsedMessage: {}", packet.dynamicParsedMessage != null ? "present" : "null");

        if (packet.parsedPayload instanceof GetPlayerTokenRspOuterClass.GetPlayerTokenRsp rsp) {
            try {
                LOGGER.info("!!! KCP KEY EXCHANGE (Proxy -> Client) !!! Starting GetPlayerTokenRsp processing");
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Response KeyId: {}", rsp.getKeyId());
                LOGGER.info("!!! KCP KEY EXCHANGE !!! ServerRandKey (encrypted): {}", rsp.getServerRandKey());

                // Server sends combined seed encrypted with the client-specific public key.
                // Proxy must decrypt it using the *corresponding private key* (from KEY_ID_PRIVATE_KEYS).
                int keyId = rsp.getKeyId(); // Get KeyId from response for decryption
                long combinedSeed = CryptoUtil.decryptServerRandKey(rsp.getServerRandKey(), keyId);
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Successfully decrypted combinedSeed: {}", combinedSeed);

                // Verify server signature (optional, but good for MITM integrity check)
                byte[] seedBytes = ByteBuffer.allocate(8).putLong(combinedSeed).array();
                if (!CryptoUtil.verifySignature(seedBytes, rsp.getSign())) {
                    LOGGER.error("!!! KCP KEY EXCHANGE (Proxy -> Client) !!! Server signature verification FAILED!");
                    // You might choose to drop the packet or alert here
                } else {
                    LOGGER.info("!!! KCP KEY EXCHANGE (Proxy -> Client) !!! Server signature verified successfully");
                }

                // Derive server's encrypt seed
                long serverEncryptSeed = combinedSeed ^ sessionData.clientSeed;
                sessionData.serverEncryptSeed = serverEncryptSeed;
                LOGGER.info("!!! KCP KEY EXCHANGE !!! clientSeed: {} (from session)", sessionData.clientSeed);
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Derived serverEncryptSeed: {} (combinedSeed ^ clientSeed)", serverEncryptSeed);

                // Debug: Show first few bytes of sessionXorKey before generation
                LOGGER.info("!!! KCP KEY EXCHANGE !!! SessionXorKey before generation (first 8 bytes): {}",
                           sessionData.sessionXorKey.length >= 8 ? HexUtils.bytesToHex(sessionData.sessionXorKey, 0, 8) : "TOO_SHORT");

                // Regenerate the exact 4096-byte XOR key used by the server
                long returnedSeed = CryptoUtil.generateEncryptKeyAndSeed(sessionData.sessionXorKey, serverEncryptSeed);
                LOGGER.info("!!! KCP KEY EXCHANGE !!! generateEncryptKeyAndSeed returned seed: {}", returnedSeed);
                LOGGER.info("!!! KCP KEY EXCHANGE !!! SessionXorKey after generation (first 8 bytes): {}",
                           HexUtils.bytesToHex(sessionData.sessionXorKey, 0, 8));

                sessionData.encryptionActive = true;
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Session encryption ACTIVATED for ConvId: {}", sessionData.clientConvId);

                // Log session state summary
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Session state summary - ConvId: {}, ClientSeed: {}, ServerEncryptSeed: {}, EncryptionActive: {}",
                           sessionData.clientConvId, sessionData.clientSeed, sessionData.serverEncryptSeed, sessionData.encryptionActive);

            } catch (Exception e) {
                LOGGER.error("Failed to decrypt serverRandKey or generate session key: {}", e.getMessage(), e);
            }
        } else {
            // Try manual parsing as fallback
            LOGGER.warn("!!! KCP KEY EXCHANGE !!! GetPlayerTokenRsp not parsed correctly, trying manual parsing");
            try {
                if (packet.payload != null && packet.payload.length > 0) {
                    GetPlayerTokenRspOuterClass.GetPlayerTokenRsp rsp = GetPlayerTokenRspOuterClass.GetPlayerTokenRsp.parseFrom(packet.payload);
                    LOGGER.info("!!! KCP KEY EXCHANGE !!! Manual parsing successful! KeyId: {}", rsp.getKeyId());

                    // Store the manually parsed payload
                    packet.parsedPayload = rsp;

                    // Recursively call the handler
                    handleGetPlayerTokenRsp(packet, sessionData);
                }
            } catch (Exception e) {
                LOGGER.error("!!! KCP KEY EXCHANGE !!! Manual parsing failed: {}", e.getMessage(), e);
            }
        }
    }

    private void logPacketDetails(KcpPacketParser.ParsedKcpPacket packet, String opcodeName, String direction) {
        // Log header information
        if (packet.parsedHeader != null) {
            PacketHeadOuterClass.PacketHead header = packet.parsedHeader;
            // Use available methods - these should work with the protobuf definition
            try {
                String seqInfo = "N/A";
                String sentMsInfo = "N/A";

                // Try to access the fields safely
                if (header != null) {
                    seqInfo = header.toString().contains("clientSequenceId") ?
                             header.getClientSequenceId() + "" : "N/A";
                    sentMsInfo = header.toString().contains("sentMs") ?
                                header.getSentMs() + "" : "N/A";
                }

                LOGGER.info("  [{}-HEADER] Seq: {}, SentMs: {}", direction, seqInfo, sentMsInfo);
            } catch (Exception e) {
                LOGGER.debug("  [{}-HEADER] Parse error: {}", direction, e.getMessage());
            }
        } else if (packet.header.length > 0) {
            LOGGER.debug("  [{}-HEADER] Raw ({} bytes): {}", direction, packet.header.length, HexUtils.bytesToHex(packet.header));
        }

        // Log payload information
        if (packet.parsedPayload != null) {
            logParsedPayload(packet.parsedPayload, opcodeName, direction);
        } else {
            // For unknown packets, log raw payload hex
            if (packet.payload.length > 0 && packet.payload.length <= 256) {
                LOGGER.debug("  [{}-PAYLOAD] Raw ({} bytes): {}", direction, packet.payload.length, HexUtils.bytesToHex(packet.payload));
            } else if (packet.payload.length > 256) {
                LOGGER.debug("  [{}-PAYLOAD] Raw ({} bytes): {}...", direction, packet.payload.length, HexUtils.bytesToHex(packet.payload, 0, 64));
            } else {
                LOGGER.debug("  [{}-PAYLOAD] Empty payload", direction);
            }
        }
    }

    private void logParsedPayload(com.google.protobuf.Message payload, String opcodeName, String direction) {
        String className = payload.getClass().getSimpleName();
        String payloadName = className.replace("OuterClass$", "").replace("$", ".");

        LOGGER.info("  [{}-PAYLOAD] {} ({})", direction, payloadName, payload.toString().length() > 200 ?
            payload.toString().substring(0, 200) + "..." : payload.toString());
    }

    // New packet handlers for enhanced analysis

    private void handlePlayerLoginReq(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        try {
            // Try to parse PlayerLoginReq if protobuf classes are available
            LOGGER.info("  [CLIENT-LOGIN] Player login request received");
            // Detailed parsing would require PlayerLoginReqOuterClass.PlayerLoginReq
        } catch (Exception e) {
            LOGGER.debug("  [CLIENT-LOGIN] Could not parse PlayerLoginReq: {}", e.getMessage());
        }
    }

    private void handlePlayerLoginRsp(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        try {
            LOGGER.info("  [SERVER-LOGIN] Player login response received");
            // Check if login was successful based on response data
            if (packet.payload.length > 4) {
                int retcode = packet.payload[0] & 0xFF | (packet.payload[1] & 0xFF) << 8 |
                             (packet.payload[2] & 0xFF) << 16 | (packet.payload[3] & 0xFF) << 24;
                LOGGER.info("  [SERVER-LOGIN] Login result retcode: {}", retcode);
            }
        } catch (Exception e) {
            LOGGER.debug("  [SERVER-LOGIN] Could not parse PlayerLoginRsp: {}", e.getMessage());
        }
    }

    private void handleEnterSceneDoneReq(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("  [CLIENT-SCENE] Enter scene done request - Scene loading complete");
    }

    private void handleEnterSceneDoneRsp(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("  [SERVER-SCENE] Enter scene done response");
    }

    private void handleSceneInitFinishReq(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("  [CLIENT-SCENE] Scene init finish request");
    }

    private void handleSceneInitFinishRsp(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("  [SERVER-SCENE] Scene init finish response");
    }

    private void handleEnterSceneReadyReq(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("  [CLIENT-SCENE] Enter scene ready request");
    }

    private void handleEnterSceneReadyRsp(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("  [SERVER-SCENE] Enter scene ready response");
    }

    private void handlePingReq(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.debug("  [CLIENT-PING] Client ping request");
        if (packet.parsedHeader != null) {
            LOGGER.debug("  [CLIENT-PING] Header data available");
        } else {
            LOGGER.debug("  [CLIENT-PING] No header data");
        }
    }

    private void handlePingRsp(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.debug("  [SERVER-PING] Server ping response");
        if (packet.parsedHeader != null) {
            LOGGER.debug("  [SERVER-PING] Header data available");
        } else {
            LOGGER.debug("  [SERVER-PING] No header data");
        }
    }

    private void handleServerTimeNotify(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("  [SERVER-TIME] Server time notification received");
        // Parse server time if possible (would need ServerTimeNotifyOuterClass.ServerTimeNotify)
    }

    /**
     * Enhanced packet details logging with dynamic proto parsing
     */
    private void logPacketDetailsWithDynamicParsing(KcpPacketParser.ParsedKcpPacket packet, String direction) {
        // Log header information
        if (packet.parsedHeader != null) {
            PacketHeadOuterClass.PacketHead header = packet.parsedHeader;
            LOGGER.info("  [{}-HEADER] Seq: {}, SentMs: {}",
                direction,
                header.getClientSequenceId(),
                header.getSentMs());
        } else {
            LOGGER.debug("  [{}-HEADER] Seq: N/A, SentMs: N/A", direction);
        }

        // Log payload information with dynamic parsing
        if (packet.dynamicParsedMessage != null) {
            if (packet.dynamicParsedMessage.isParsedSuccessfully()) {
                LOGGER.info("  [{}-PAYLOAD] {} parsed successfully", direction, packet.dynamicParsedMessage.messageClassName);

                // Log the parsed protobuf content (truncated for readability)
                String displayContent = packet.dynamicParsedMessage.getDisplayString();
                if (displayContent != null && displayContent.length() > 200) {
                    displayContent = displayContent.substring(0, 200) + "...";
                }
                LOGGER.debug("  [{}-CONTENT] {}", direction, displayContent);
            } else {
                // Fallback to raw hex display if parsing failed
                LOGGER.debug("  [{}-PAYLOAD] Raw ({} bytes): {}",
                    direction,
                    packet.payload.length,
                    HexUtils.bytesToHex(packet.payload, 0, Math.min(64, packet.payload.length)));
            }
        } else {
            // Fallback to raw display if no dynamic parsing available
            LOGGER.debug("  [{}-PAYLOAD] Raw ({} bytes): {}",
                direction,
                packet.payload.length,
                HexUtils.bytesToHex(packet.payload, 0, Math.min(64, packet.payload.length)));
        }

        // Additional metadata
        if (packet.headerLength > 0) {
            LOGGER.debug("  [{}-METADATA] Header: {} bytes, Payload: {} bytes, Opcode: {}",
                direction, packet.headerLength, packet.payloadLength, packet.opcode);
        }
    }
}
