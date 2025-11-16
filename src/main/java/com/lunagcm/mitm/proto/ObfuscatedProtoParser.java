package com.lunagcm.mitm.proto;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser for obfuscated proto definitions from game.proto
 * <p>
 * This class provides fallback parsing for opcodes that don't have corresponding
 * Java classes but have definitions in the game.proto file with obfuscated field names.
 */
public class ObfuscatedProtoParser {
    private static final Logger LOGGER = LoggerFactory.getLogger(ObfuscatedProtoParser.class);

    // Cache for opcode -> message definition mappings
    private static final Map<Integer, ObfuscatedMessage> OPCODE_MESSAGE_CACHE = new HashMap<>();

    // Regex patterns for parsing proto definitions
    private static final Pattern CMDID_PATTERN = Pattern.compile("// CmdID: (\\d+)");
    private static final Pattern MESSAGE_PATTERN = Pattern.compile("message (\\w+) \\{([^}]*)\\}", Pattern.DOTALL);
    private static final Pattern FIELD_PATTERN = Pattern.compile("(repeated\\s+)?(\\w+)\\s+(\\w+)\\s*=\\s*(\\d+);");

    static {
        initializeObfuscatedMappings();
    }

    /**
     * Initialize opcode to obfuscated message mappings from game.proto
     */
    private static void initializeObfuscatedMappings() {
        try {
            String protoFile = "src/main/proto/game.proto";
            BufferedReader reader = new BufferedReader(new FileReader(protoFile));

            String line;
            Integer currentCmdId = null;
            String currentMessageName = null;

            while ((line = reader.readLine()) != null) {
                line = line.trim();

                // Check for CmdID
                if (line.startsWith("// CmdID: ")) {
                    String cmdIdStr = line.substring("// CmdID: ".length()).trim();
                    try {
                        currentCmdId = Integer.parseInt(cmdIdStr);
                        LOGGER.debug("Found CmdID: {}", currentCmdId);
                    } catch (NumberFormatException e) {
                        LOGGER.debug("Failed to parse CmdID: {}", cmdIdStr);
                        currentCmdId = null;
                    }
                    continue;
                }

                // Check for message definition
                if (line.startsWith("message ") && currentCmdId != null) {
                    // Extract message name
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 2) {
                        currentMessageName = parts[1];
                        // Create a simple message object with just the name
                        ObfuscatedMessage message = new ObfuscatedMessage(currentMessageName);
                        OPCODE_MESSAGE_CACHE.put(currentCmdId, message);
                        LOGGER.debug("Mapped obfuscated opcode {} -> {}", currentCmdId, currentMessageName);

                        // Reset for next message
                        currentCmdId = null;
                        currentMessageName = null;
                    }
                }
            }

            reader.close();
            LOGGER.info("Loaded {} obfuscated opcode mappings from game.proto", OPCODE_MESSAGE_CACHE.size());

        } catch (IOException e) {
            LOGGER.warn("Could not load game.proto file: {}", e.getMessage());
        } catch (Exception e) {
            LOGGER.error("Error parsing game.proto: {}", e.getMessage(), e);
        }
    }

    // Removed parseMessageDefinition - no longer needed for simplified approach

    /**
     * Try to parse an opcode using obfuscated proto definitions
     */
    public static ObfuscatedParseResult parseObfuscatedMessage(int opcode, byte[] payload) {
        if (payload == null || payload.length == 0) {
            return new ObfuscatedParseResult(opcode, "Empty", null, false);
        }

        ObfuscatedMessage messageDef = OPCODE_MESSAGE_CACHE.get(opcode);
        if (messageDef == null) {
            return new ObfuscatedParseResult(opcode, "UNKNOWN_" + opcode, null, false);
        }

        try {
            // Simple parsing - just show the message name and raw hex for now
            String hexContent = bytesToHex(payload, 0, Math.min(payload.length, 64));
            String parsedContent = String.format("Obfuscated message: %s\nRaw payload (%d bytes): %s%s",
                messageDef.name, payload.length, hexContent, payload.length > 64 ? "..." : "");

            return new ObfuscatedParseResult(opcode, messageDef.name, parsedContent, true);

        } catch (Exception e) {
            LOGGER.debug("Failed to parse obfuscated opcode {} with message {}: {}",
                        opcode, messageDef.name, e.getMessage());
            return new ObfuscatedParseResult(opcode, messageDef.name, "Parse failed: " + e.getMessage(), false);
        }
    }

    /**
     * Basic protobuf wire format parsing for obfuscated fields
     */
    private static String parseProtoWireFormat(byte[] data, ObfuscatedMessage messageDef) {
        StringBuilder result = new StringBuilder();
        result.append("Obfuscated proto fields:\n");

        int pos = 0;
        while (pos < data.length) {
            if (pos + 1 >= data.length) break;

            // Read varint key (field_number << 3 | wire_type)
            long key = readVarint(data, pos);
            pos += getVarintSize(key);

            int fieldNumber = (int) (key >>> 3);
            int wireType = (int) (key & 0x07);

            ObfuscatedField field = messageDef.getField(fieldNumber);
            String fieldName = field != null ? field.name : "unknown_" + fieldNumber;
            String fieldType = field != null ? field.type : "unknown";

            result.append(String.format("  %s (field %d, type %s, wire %d): ", fieldName, fieldNumber, fieldType, wireType));

            try {
                switch (wireType) {
                    case 0: // Varint
                        long varint = readVarint(data, pos);
                        pos += getVarintSize(varint);
                        result.append(varint);
                        break;

                    case 1: // 64-bit
                        if (pos + 8 <= data.length) {
                            long fixed64 = readFixed64(data, pos);
                            pos += 8;
                            result.append(fixed64);
                        } else {
                            result.append("incomplete");
                            pos = data.length;
                        }
                        break;

                    case 2: // Length-delimited
                        int length = (int) readVarint(data, pos);
                        pos += getVarintSize(length);
                        if (pos + length <= data.length) {
                            String hex = bytesToHex(data, pos, Math.min(length, 32));
                            result.append(String.format("%d bytes: %s%s", length, hex, length > 32 ? "..." : ""));
                            pos += length;
                        } else {
                            result.append("incomplete");
                            pos = data.length;
                        }
                        break;

                    case 5: // 32-bit
                        if (pos + 4 <= data.length) {
                            int fixed32 = readFixed32(data, pos);
                            pos += 4;
                            result.append(fixed32);
                        } else {
                            result.append("incomplete");
                            pos = data.length;
                        }
                        break;

                    default:
                        result.append("unsupported wire type");
                        pos = data.length; // End parsing
                        break;
                }
            } catch (Exception e) {
                result.append("parse error: ").append(e.getMessage());
                break;
            }

            result.append("\n");
        }

        return result.toString();
    }

    // Helper methods for wire format parsing
    private static long readVarint(byte[] data, int pos) {
        long result = 0;
        int shift = 0;
        int b;

        do {
            if (pos >= data.length) break;
            b = data[pos++] & 0xFF;
            result |= (b & 0x7FL) << shift;
            shift += 7;
        } while ((b & 0x80) != 0 && shift < 64);

        return result;
    }

    private static int getVarintSize(long value) {
        if (value < 0) return 1;
        int size = 0;
        do {
            size++;
            value >>>= 7;
        } while (value != 0 && size < 10);
        return size;
    }

    private static long readFixed64(byte[] data, int pos) {
        return ((long)data[pos] & 0xFF) |
               (((long)data[pos + 1] & 0xFF) << 8) |
               (((long)data[pos + 2] & 0xFF) << 16) |
               (((long)data[pos + 3] & 0xFF) << 24) |
               (((long)data[pos + 4] & 0xFF) << 32) |
               (((long)data[pos + 5] & 0xFF) << 40) |
               (((long)data[pos + 6] & 0xFF) << 48) |
               (((long)data[pos + 7] & 0xFF) << 56);
    }

    private static int readFixed32(byte[] data, int pos) {
        return (data[pos] & 0xFF) |
               ((data[pos + 1] & 0xFF) << 8) |
               ((data[pos + 2] & 0xFF) << 16) |
               ((data[pos + 3] & 0xFF) << 24);
    }

    private static String bytesToHex(byte[] data, int offset, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(length, data.length - offset); i++) {
            sb.append(String.format("%02X", data[offset + i]));
        }
        return sb.toString();
    }

    /**
     * Get the obfuscated message name for an opcode
     */
    public static String getObfuscatedMessageName(int opcode) {
        ObfuscatedMessage message = OPCODE_MESSAGE_CACHE.get(opcode);
        return message != null ? message.name : null;
    }

    /**
     * Check if an opcode has an obfuscated definition
     */
    public static boolean hasObfuscatedDefinition(int opcode) {
        return OPCODE_MESSAGE_CACHE.containsKey(opcode);
    }

    // Data structures for obfuscated message definitions
    public static class ObfuscatedMessage {
        public final String name;

        public ObfuscatedMessage(String name) {
            this.name = name;
        }

        // Simplified - no field parsing for now
        public ObfuscatedField getField(int fieldNumber) {
            return null; // Not implemented in this simple version
        }
    }

    public static class ObfuscatedField {
        public final int fieldNumber;
        public final String name;
        public final String type;
        public final boolean repeated;

        public ObfuscatedField(int fieldNumber, String name, String type, boolean repeated) {
            this.fieldNumber = fieldNumber;
            this.name = name;
            this.type = type;
            this.repeated = repeated;
        }
    }

    public static class ObfuscatedParseResult {
        public final int opcode;
        public final String messageName;
        public final String parsedContent;
        public final boolean parsedSuccessfully;

        public ObfuscatedParseResult(int opcode, String messageName, String parsedContent, boolean parsedSuccessfully) {
            this.opcode = opcode;
            this.messageName = messageName;
            this.parsedContent = parsedContent;
            this.parsedSuccessfully = parsedSuccessfully;
        }

        public String getDisplayString() {
            if (!parsedSuccessfully) {
                return "Parse failed for " + messageName;
            }
            return parsedContent;
        }
    }
}