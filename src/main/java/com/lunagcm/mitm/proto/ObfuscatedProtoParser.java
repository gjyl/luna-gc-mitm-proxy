package com.lunagcm.mitm.proto;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.Collection;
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
            ObfuscatedMessage currentMessage = null;
            boolean inMessage = false;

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
                if (line.startsWith("message ")) {
                    // Save previous message if exists
                    if (currentMessage != null && currentCmdId != null) {
                        OPCODE_MESSAGE_CACHE.put(currentCmdId, currentMessage);
                        LOGGER.debug("Mapped obfuscated opcode {} -> {} ({} fields)",
                            currentCmdId, currentMessage.name, currentMessage.fields.size());
                    }

                    // Start new message
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 2) {
                        currentMessageName = parts[1].replaceAll("[:{}\\s]", "");
                        currentMessage = new ObfuscatedMessage(currentMessageName);
                        inMessage = true;
                        LOGGER.debug("Parsing message: {}", currentMessageName);
                    }
                    continue;
                }

                // Check for message end
                if (line.equals("}") && inMessage) {
                    // Save completed message
                    if (currentMessage != null && currentCmdId != null) {
                        OPCODE_MESSAGE_CACHE.put(currentCmdId, currentMessage);
                        LOGGER.debug("Mapped obfuscated opcode {} -> {} ({} fields)",
                            currentCmdId, currentMessage.name, currentMessage.fields.size());
                    }

                    // Reset for next message
                    currentCmdId = null;
                    currentMessageName = null;
                    currentMessage = null;
                    inMessage = false;
                    continue;
                }

                // Parse field definitions within message
                if (inMessage && currentCmdId != null && currentMessage != null &&
                    (line.startsWith("repeated ") || line.startsWith("optional ") ||
                     line.startsWith("required ") || line.matches("^[a-zA-Z].*=.*;.*"))) {

                    try {
                        parseFieldDefinition(line, currentMessage);
                    } catch (Exception e) {
                        LOGGER.debug("Failed to parse field: {} - {}", line, e.getMessage());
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

    /**
     * Parse a single field definition line
     */
    private static void parseFieldDefinition(String line, ObfuscatedMessage message) {
        // Remove comments and clean up
        String cleanLine = line.split("//")[0].trim();
        if (cleanLine.isEmpty() || !cleanLine.endsWith(";")) return;

        // Remove semicolon and clean
        cleanLine = cleanLine.substring(0, cleanLine.length() - 1).trim();

        // Handle field definitions like:
        // "repeated uint32 JPFLCICDNFD = 12"
        // "bool AGAOKIPIPDH = 8"
        // "required string NAME = 1"
        // "optional bytes DATA = 2"

        String[] parts = cleanLine.split("\\s+");
        if (parts.length < 3) return;

        boolean repeated = false;
        boolean optional = false;
        boolean required = false;
        int typeIndex = 0;
        int nameIndex = 1;

        // Check for field modifiers
        if (parts[0].equals("repeated")) {
            repeated = true;
            typeIndex = 1;
            nameIndex = 2;
        } else if (parts[0].equals("optional")) {
            optional = true;
            typeIndex = 1;
            nameIndex = 2;
        } else if (parts[0].equals("required")) {
            required = true;
            typeIndex = 1;
            nameIndex = 2;
        }

        if (nameIndex >= parts.length) return;

        String type = parts[typeIndex];
        String name = parts[nameIndex];

        // Find the equals sign
        int equalsIndex = -1;
        for (int i = nameIndex + 1; i < parts.length; i++) {
            if (parts[i].equals("=")) {
                equalsIndex = i + 1;
                break;
            }
        }

        if (equalsIndex >= parts.length) return;

        String numberStr = parts[equalsIndex];

        try {
            int fieldNumber = Integer.parseInt(numberStr);
            ObfuscatedField field = new ObfuscatedField(fieldNumber, name, type, repeated, optional, required);
            message.addField(field);
            LOGGER.debug("  Added field {}: {} {} {}", fieldNumber,
                repeated ? "repeated" : optional ? "optional" : required ? "required" : "", type, name);
        } catch (NumberFormatException e) {
            LOGGER.debug("Failed to parse field number from: {}", numberStr);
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
            // Enhanced wire format parsing with field information
            String parsedContent = parseProtoWireFormatWithFields(payload, messageDef);
            return new ObfuscatedParseResult(opcode, messageDef.name, parsedContent, true);

        } catch (Exception e) {
            LOGGER.debug("Failed to parse obfuscated opcode {} with message {}: {}",
                        opcode, messageDef.name, e.getMessage());
            return new ObfuscatedParseResult(opcode, messageDef.name, "Parse failed: " + e.getMessage(), false);
        }
    }

    /**
     * Parse protobuf wire format with field information
     */
    private static String parseProtoWireFormatWithFields(byte[] data, ObfuscatedMessage messageDef) {
        StringBuilder result = new StringBuilder();
        result.append("Obfuscated proto message: ").append(messageDef.name).append("\n");

        int pos = 0;
        int fieldCount = 0;
        while (pos < data.length) {
            if (pos + 1 >= data.length) break;

            try {
                // Read varint key (field_number << 3 | wire_type)
                long key = readVarint(data, pos);
                int keySize = getVarintSize(key);
                pos += keySize;

                int fieldNumber = (int) (key >>> 3);
                int wireType = (int) (key & 0x07);

                ObfuscatedField field = messageDef.getField(fieldNumber);
                String fieldName = field != null ? field.name : "unknown_" + fieldNumber;
                String fieldType = field != null ? field.type : "unknown";
                String fieldModifier = field != null ? field.getFieldModifier() : "";

                result.append(String.format("  Field %d: %s", fieldCount++, fieldName));
                if (!fieldModifier.isEmpty()) {
                    result.append(" (").append(fieldModifier).append(")");
                }
                result.append(String.format(" [%s, wire_type=%d]", fieldType, wireType));

                // Parse the field value based on wire type and field type
                String fieldValue = parseFieldValue(data, pos, wireType, field);
                result.append(" = ").append(fieldValue);

                result.append("\n");

                // Move position past the field value
                pos = calculateNextPosition(data, pos, wireType, field);

            } catch (Exception e) {
                result.append(String.format("  Parse error at position %d: %s\n", pos, e.getMessage()));
                break;
            }
        }

        if (fieldCount == 0) {
            result.append("  (No fields found - empty or invalid data)\n");
        }

        // Add raw hex for reference
        String hexContent = bytesToHex(data, 0, Math.min(data.length, 32));
        result.append(String.format("Raw payload (%d bytes): %s%s\n",
            data.length, hexContent, data.length > 32 ? "..." : ""));

        return result.toString();
    }

    /**
     * Parse field value based on wire type and field definition
     */
    private static String parseFieldValue(byte[] data, int pos, int wireType, ObfuscatedField field) {
        try {
            switch (wireType) {
                case 0: // Varint
                    long value = readVarint(data, pos);
                    if (field != null && field.isBoolType()) {
                        return String.valueOf(value != 0);
                    } else if (field != null && field.isNumericType()) {
                        return String.valueOf(value);
                    }
                    return String.valueOf(value);

                case 1: // 64-bit
                    if (pos + 8 <= data.length) {
                        long fixed64Value = readFixed64(data, pos);
                        return String.valueOf(fixed64Value);
                    }
                    return "insufficient data for 64-bit";

                case 2: // Length-delimited
                    int length = (int) readVarint(data, pos);
                    int dataPos = pos + getVarintSize(length);
                    if (dataPos + length <= data.length) {
                        if (field != null && field.isStringType()) {
                            String strValue = new String(data, dataPos, length, "UTF-8");
                            return String.format("\"%s\"", truncateString(strValue, 50));
                        } else if (field != null && field.isBytesType()) {
                            return String.format("bytes[%d]", length);
                        } else if (field != null && field.isCustomType()) {
                            // For custom types, show hex and attempt nested parsing
                            String hexValue = bytesToHex(data, dataPos, Math.min(length, 32));
                            return String.format("custom(%d): %s%s", length, hexValue, length > 32 ? "..." : "");
                        } else {
                            // Unknown type, show hex
                            String hexValue = bytesToHex(data, dataPos, Math.min(length, 32));
                            return String.format("data[%d]: %s%s", length, hexValue, length > 32 ? "..." : "");
                        }
                    }
                    return "insufficient data for length-delimited";

                case 5: // 32-bit
                    if (pos + 4 <= data.length) {
                        int fixed32Value = readFixed32(data, pos);
                        return String.valueOf(fixed32Value);
                    }
                    return "insufficient data for 32-bit";

                default:
                    return String.format("unsupported wire_type %d", wireType);
            }
        } catch (Exception e) {
            return String.format("parse error: %s", e.getMessage());
        }
    }

    /**
     * Calculate the next position after parsing a field value
     */
    private static int calculateNextPosition(byte[] data, int pos, int wireType, ObfuscatedField field) {
        try {
            switch (wireType) {
                case 0: // Varint
                    return pos + getVarintSize(readVarint(data, pos));

                case 1: // 64-bit
                    return pos + 8;

                case 2: // Length-delimited
                    int length = (int) readVarint(data, pos);
                    return pos + getVarintSize(length) + length;

                case 5: // 32-bit
                    return pos + 4;

                default:
                    return pos + 1; // Skip at least one byte to avoid infinite loop
            }
        } catch (Exception e) {
            return pos + 1; // Fallback: skip one byte
        }
    }

    /**
     * Truncate string for display
     */
    private static String truncateString(String str, int maxLength) {
        if (str.length() <= maxLength) {
            return str;
        }
        return str.substring(0, maxLength) + "...";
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
        public final Map<Integer, ObfuscatedField> fields = new HashMap<>();

        public ObfuscatedMessage(String name) {
            this.name = name;
        }

        public void addField(ObfuscatedField field) {
            fields.put(field.fieldNumber, field);
        }

        public ObfuscatedField getField(int fieldNumber) {
            return fields.get(fieldNumber);
        }

        public Collection<ObfuscatedField> getAllFields() {
            return fields.values();
        }

        public int getFieldCount() {
            return fields.size();
        }
    }

    public static class ObfuscatedField {
        public final int fieldNumber;
        public final String name;
        public final String type;
        public final boolean repeated;
        public final boolean optional;
        public final boolean required;

        public ObfuscatedField(int fieldNumber, String name, String type, boolean repeated, boolean optional, boolean required) {
            this.fieldNumber = fieldNumber;
            this.name = name;
            this.type = type;
            this.repeated = repeated;
            this.optional = optional;
            this.required = required;
        }

        // Legacy constructor for compatibility
        public ObfuscatedField(int fieldNumber, String name, String type, boolean repeated) {
            this(fieldNumber, name, type, repeated, false, false);
        }

        public String getFieldModifier() {
            if (repeated) return "repeated";
            if (optional) return "optional";
            if (required) return "required";
            return "";
        }

        public boolean isNumericType() {
            return type.equals("uint32") || type.equals("uint64") || type.equals("int32") || type.equals("int64") ||
                   type.equals("sint32") || type.equals("sint64") || type.equals("fixed32") || type.equals("fixed64") ||
                   type.equals("sfixed32") || type.equals("sfixed64");
        }

        public boolean isStringType() {
            return type.equals("string");
        }

        public boolean isBytesType() {
            return type.equals("bytes");
        }

        public boolean isBoolType() {
            return type.equals("bool");
        }

        public boolean isCustomType() {
            return !isNumericType() && !isStringType() && !isBytesType() && !isBoolType();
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