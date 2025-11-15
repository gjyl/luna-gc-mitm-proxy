package com.lunagcm.mitm.kcp;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Parser;
import com.lunagcm.mitm.proto.game.proto.GetPlayerTokenReqOuterClass;
import com.lunagcm.mitm.proto.game.proto.GetPlayerTokenRspOuterClass;
import com.lunagcm.mitm.proto.game.proto.PacketHeadOuterClass;
import com.lunagcm.mitm.utils.HexUtils;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class KcpPacketParser {
    private static final Logger LOGGER = LoggerFactory.getLogger(KcpPacketParser.class);

    private static final int MAGIC1 = 0x4567; // 17767
    private static final int MAGIC2 = 0x89AB; // -30293

    public static ParsedKcpPacket parse(byte[] data, String source, long convId, KcpSessionData sessionData) {
        ByteBuf buffer = Unpooled.wrappedBuffer(data);
        ParsedKcpPacket parsedPacket = new ParsedKcpPacket();
        parsedPacket.source = source;
        parsedPacket.convId = convId;

        try {
            if (buffer.readableBytes() < 12) { // Minimum packet size (2+2+2+4+2)
                LOGGER.warn("[{}] KCP Packet too short to be valid: {} bytes", source, buffer.readableBytes());
                return null;
            }

            int magic1 = buffer.readUnsignedShort();
            if (magic1 != MAGIC1) {
                LOGGER.warn("[{}] KCP Packet invalid magic1: Expected {}, Got {} (Hex: {})", source, MAGIC1, magic1, HexUtils.bytesToHex(Unpooled.wrappedBuffer(data, 0, 2).array()));
                return null;
            }

            parsedPacket.opcode = buffer.readUnsignedShort();
            parsedPacket.headerLength = buffer.readUnsignedShort();
            parsedPacket.payloadLength = buffer.readInt();

            if (buffer.readableBytes() < parsedPacket.headerLength + parsedPacket.payloadLength + 2) {
                LOGGER.warn("[{}] KCP Packet incomplete data for opcode {}: Expected {} bytes, Available {} bytes",
                        source, parsedPacket.opcode, parsedPacket.headerLength + parsedPacket.payloadLength + 2, buffer.readableBytes());
                return null;
            }

            parsedPacket.header = new byte[parsedPacket.headerLength];
            buffer.readBytes(parsedPacket.header);
            parsedPacket.payload = new byte[parsedPacket.payloadLength];
            buffer.readBytes(parsedPacket.payload);

            int magic2 = buffer.readUnsignedShort();
            if (magic2 != MAGIC2) {
                LOGGER.warn("[{}] KCP Packet invalid magic2 for opcode {}: Expected {}, Got {} (Hex: {})", source, parsedPacket.opcode, MAGIC2, magic2, HexUtils.bytesToHex(Unpooled.wrappedBuffer(data, data.length - 2, 2).array()));
                return null;
            }

            // Try to parse Protobuf messages if encryption is active or during key exchange
            try {
                parsedPacket.parsedHeader = PacketHeadOuterClass.PacketHead.parseFrom(parsedPacket.header);
            } catch (InvalidProtocolBufferException e) {
                LOGGER.warn("[{}] Failed to parse PacketHead for opcode {}: {}", source, parsedPacket.opcode, e.getMessage());
            }

            switch (parsedPacket.opcode) {
                case 5254: // GetPlayerTokenReq
                    parsedPacket.parsedPayload = GetPlayerTokenReqOuterClass.GetPlayerTokenReq.parseFrom(parsedPacket.payload);
                    break;
                case 4889: // GetPlayerTokenRsp
                    parsedPacket.parsedPayload = GetPlayerTokenRspOuterClass.GetPlayerTokenRsp.parseFrom(parsedPacket.payload);
                    break;
                // Add more cases for other opcodes if you want to parse their payloads
                default:
                    // LOGGER.debug("[{}] Unhandled opcode {}. Raw payload: {}", source, parsedPacket.opcode, HexUtils.bytesToHex(parsedPacket.payload));
                    break;
            }

        } catch (Exception e) {
            LOGGER.error("[{}] Error parsing KCP packet (convId {}): {}", source, convId, e.getMessage(), e);
            return null;
        } finally {
            buffer.release();
        }
        return parsedPacket;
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
        public com.google.protobuf.Message parsedPayload; // Generic Protobuf Message
    }
}
