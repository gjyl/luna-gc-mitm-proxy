package com.lunagcm.mitm.kcp;

import com.google.protobuf.GeneratedMessageV3;
import com.lunagcm.mitm.crypto.CryptoUtil;
import com.lunagcm.mitm.proto.game.proto.GetPlayerTokenReqOuterClass;
import com.lunagcm.mitm.proto.game.proto.GetPlayerTokenRspOuterClass;
import com.lunagcm.mitm.utils.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;

public class KcpPacketHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(KcpPacketHandler.class);

    public void handleClientPacket(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("[Client -> Proxy] ConvId: {}, Opcode: {}", packet.convId, packet.opcode);
        logPacketDetails(packet);

        switch (packet.opcode) {
            case 5254: // GetPlayerTokenReq
                handleGetPlayerTokenReq(packet, sessionData);
                break;
            // Add more client-specific handlers if needed
            default:
                break;
        }
    }

    public void handleServerPacket(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        LOGGER.info("[Proxy -> Server] ConvId: {}, Opcode: {}", packet.convId, packet.opcode);
        logPacketDetails(packet);

        switch (packet.opcode) {
            case 4889: // GetPlayerTokenRsp
                handleGetPlayerTokenRsp(packet, sessionData);
                break;
            // Add more server-specific handlers if needed
            default:
                break;
        }
    }

    private void handleGetPlayerTokenReq(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        if (packet.parsedPayload instanceof GetPlayerTokenReqOuterClass.GetPlayerTokenReq req) {
            try {
                // Client sends its seed encrypted with server's signing public key.
                // Proxy can decrypt it using server's signing private key (CUR_SIGNING_KEY).
                long clientSeed = CryptoUtil.decryptClientRandKey(req.getClientRandKey());
                sessionData.clientSeed = clientSeed;
                LOGGER.info("!!! KCP KEY EXCHANGE (Client -> Proxy) !!! Decrypted clientSeed: {}", clientSeed);
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Client KeyId: {}", req.getKeyId());
            } catch (Exception e) {
                LOGGER.error("Failed to decrypt clientRandKey: {}", e.getMessage());
            }
        }
    }

    private void handleGetPlayerTokenRsp(KcpPacketParser.ParsedKcpPacket packet, KcpSessionData sessionData) {
        if (packet.parsedPayload instanceof GetPlayerTokenRspOuterClass.GetPlayerTokenRsp rsp) {
            try {
                // Server sends combined seed encrypted with the client-specific public key.
                // Proxy must decrypt it using the *corresponding private key* (from KEY_ID_PRIVATE_KEYS).
                int keyId = rsp.getKeyId(); // Get KeyId from response for decryption
                long combinedSeed = CryptoUtil.decryptServerRandKey(rsp.getServerRandKey(), keyId);

                // Verify server signature (optional, but good for MITM integrity check)
                byte[] seedBytes = ByteBuffer.allocate(8).putLong(combinedSeed).array();
                if (!CryptoUtil.verifySignature(seedBytes, rsp.getSign())) {
                    LOGGER.error("!!! KCP KEY EXCHANGE (Proxy -> Client) !!! Server signature verification FAILED!");
                    // You might choose to drop the packet or alert here
                } else {
                    LOGGER.info("!!! KCP KEY EXCHANGE (Proxy -> Client) !!! Server signature verified.");
                }

                // Derive server's encrypt seed
                long serverEncryptSeed = combinedSeed ^ sessionData.clientSeed;
                sessionData.serverEncryptSeed = serverEncryptSeed;

                // Regenerate the exact 4096-byte XOR key used by the server
                CryptoUtil.generateEncryptKeyAndSeed(sessionData.sessionXorKey, serverEncryptSeed);
                sessionData.encryptionActive = true;

                LOGGER.info("!!! KCP KEY EXCHANGE (Proxy -> Client) !!! Decrypted combinedSeed: {}", combinedSeed);
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Derived serverEncryptSeed: {}", serverEncryptSeed);
                LOGGER.info("!!! KCP KEY EXCHANGE !!! Session XOR Key established. Encryption ACTIVE for ConvId: {}", sessionData.clientConvId);
            } catch (Exception e) {
                LOGGER.error("Failed to decrypt serverRandKey or generate session key: {}", e.getMessage());
            }
        }
    }

    private void logPacketDetails(KcpPacketParser.ParsedKcpPacket packet) {
        if (packet.parsedHeader != null) {
            LOGGER.debug("  Header: ClientSequenceId={}, SentMs={}", packet.parsedHeader.getClientSequenceId(), packet.parsedHeader.getSentMs());
        } else {
            LOGGER.debug("  Header: raw ({})", HexUtils.bytesToHex(packet.header));
        }

        if (packet.parsedPayload != null) {
            LOGGER.debug("  Payload (Proto {}): {}", packet.parsedPayload.getClass().getSimpleName(), packet.parsedPayload);
        } else {
            LOGGER.debug("  Payload (raw {} bytes): {}", packet.payload.length, HexUtils.bytesToHex(packet.payload));
        }
    }
}
