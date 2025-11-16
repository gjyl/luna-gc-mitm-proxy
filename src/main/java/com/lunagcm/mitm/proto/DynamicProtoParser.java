package com.lunagcm.mitm.proto;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dynamic Proto Message Parser for LunaGC KCP Packets
 * <p>
 * This class provides automatic protobuf message parsing based on opcode mappings
 * from the original LunaGC 6.1.0 server, eliminating the need for manual opcode
 * to message mappings.
 */
public class DynamicProtoParser {
    private static final Logger LOGGER = LoggerFactory.getLogger(DynamicProtoParser.class);

    // Cache for opcode -> message class mappings
    private static final Map<Integer, Class<?>> MESSAGE_CLASS_CACHE = new ConcurrentHashMap<>();

    // Cache for opcode -> message name mappings
    private static final Map<Integer, String> OPCODE_NAME_CACHE = new ConcurrentHashMap<>();

    // Cache for reflection methods
    private static final Map<Class<?>, Method> PARSE_METHOD_CACHE = new ConcurrentHashMap<>();

    // Proto class name patterns to try
    private static final String[] PROTO_CLASS_PATTERNS = {
        "emu.grasscutter.net.proto.{name}OuterClass${name}",
        "emu.grasscutter.net.proto.{name}OuterClass",
        "emu.grasscutter.net.proto.{name}"
    };

    static {
        initializeOpcodeMappings();
    }

    /**
     * Initialize opcode to message name mappings from PacketOpcodes
     */
    private static void initializeOpcodeMappings() {
        try {
            // Load PacketOpcodes class from Grasscutter
            Class<?> packetOpcodesClass = Class.forName("emu.grasscutter.net.packet.PacketOpcodes");

            // Iterate through all static fields to get opcode constants
            for (Field field : packetOpcodesClass.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) &&
                    java.lang.reflect.Modifier.isFinal(field.getModifiers()) &&
                    field.getType() == int.class) {

                    try {
                        int opcode = field.getInt(null);
                        String opcodeName = field.getName();

                        // Skip the LOOP_PACKETS field and other non-opcode fields
                        if (opcodeName.equals("LOOP_PACKETS") ||
                            java.lang.reflect.Modifier.isPrivate(field.getModifiers())) {
                            continue;
                        }

                        // Store mapping
                        OPCODE_NAME_CACHE.put(opcode, opcodeName);

                        // Try to determine the corresponding proto class name
                        String protoClassName = inferProtoClassName(opcodeName);
                        if (protoClassName != null) {
                            try {
                                Class<?> protoClass = Class.forName(protoClassName);
                                MESSAGE_CLASS_CACHE.put(opcode, protoClass);
                                LOGGER.info("Mapped opcode {} -> {} -> {}", opcode, opcodeName, protoClassName);
                            } catch (ClassNotFoundException e) {
                                LOGGER.debug("Proto class not found for {}: {}", opcodeName, protoClassName);
                            }
                        }

                    } catch (Exception e) {
                        // Skip fields that can't be accessed or mapped
                        LOGGER.debug("Could not map field {}: {}", field.getName(), e.getMessage());
                    }
                }
            }

            LOGGER.info("Initialized {} opcode mappings from PacketOpcodes", OPCODE_NAME_CACHE.size());
            LOGGER.info("Successfully mapped {} opcodes to proto classes", MESSAGE_CLASS_CACHE.size());

        } catch (ClassNotFoundException e) {
            LOGGER.error("Could not find PacketOpcodes class. Dynamic proto parsing will be limited.", e);
        }
    }

    /**
     * Infer the protobuf class name from opcode field name
     */
    private static String inferProtoClassName(String opcodeName) {
        // Remove common prefixes and normalize
        String protoName = opcodeName;

        // Handle patterns like "GetPlayerTokenReq" -> "GetPlayerTokenReq"
        if (opcodeName.startsWith("Get") && opcodeName.endsWith("Req")) {
            protoName = opcodeName; // Keep as is
        }
        // Handle patterns like "GetPlayerTokenRsp" -> "GetPlayerTokenRsp"
        else if (opcodeName.startsWith("Get") && opcodeName.endsWith("Rsp")) {
            protoName = opcodeName; // Keep as is
        }
        // Handle notification patterns
        else if (opcodeName.endsWith("Notify")) {
            protoName = opcodeName; // Keep as is
        }
        // Handle other patterns
        else {
            // Convert field name to proto class name
            protoName = opcodeName;
        }

        // Try different class naming patterns
        for (String pattern : PROTO_CLASS_PATTERNS) {
            String className = pattern.replace("{name}", protoName);
            try {
                Class.forName(className);
                return className;
            } catch (ClassNotFoundException e) {
                // Try next pattern
            }
        }

        return null;
    }

    /**
     * Parse a protobuf message from payload data using opcode-based dynamic discovery
     */
    public static ParsedProtoMessage parseMessage(int opcode, byte[] payload) {
        if (payload == null || payload.length == 0) {
            return new ParsedProtoMessage(opcode, "Empty", null, null);
        }

        // Get opcode name
        String opcodeName = OPCODE_NAME_CACHE.getOrDefault(opcode, "UNKNOWN_" + opcode);

        LOGGER.debug("Parsing opcode {} ({}) with {} bytes", opcode, opcodeName, payload.length);

        // Try to parse with known proto class
        Class<?> messageClass = MESSAGE_CLASS_CACHE.get(opcode);
        if (messageClass != null) {
            try {
                Method parseMethod = getParseMethod(messageClass);
                if (parseMethod != null) {
                    Object message = parseMethod.invoke(null, (Object) payload);
                    LOGGER.debug("Successfully parsed opcode {} with class {}", opcode, messageClass.getSimpleName());
                    return new ParsedProtoMessage(opcode, opcodeName, messageClass.getSimpleName(), message);
                }
            } catch (Exception e) {
                LOGGER.debug("Failed to parse opcode {} with class {}: {}", opcode, messageClass.getSimpleName(), e.getMessage());
            }
        } else {
            LOGGER.debug("No cached proto class for opcode {} ({})", opcode, opcodeName);
        }

        // Try to infer and load proto class dynamically
        String inferredClassName = inferProtoClassName(opcodeName);
        if (inferredClassName != null) {
            LOGGER.debug("Trying inferred class for opcode {}: {}", opcode, inferredClassName);
            try {
                Class<?> inferredClass = Class.forName(inferredClassName);
                Method parseMethod = getParseMethod(inferredClass);
                if (parseMethod != null) {
                    Object message = parseMethod.invoke(null, (Object) payload);
                    // Cache for future use
                    MESSAGE_CLASS_CACHE.put(opcode, inferredClass);
                    LOGGER.info("Successfully parsed opcode {} with inferred class {}", opcode, inferredClass.getSimpleName());
                    return new ParsedProtoMessage(opcode, opcodeName, inferredClass.getSimpleName(), message);
                }
            } catch (Exception e) {
                LOGGER.debug("Could not parse with inferred class {}: {}", inferredClassName, e.getMessage());
            }
        } else {
            LOGGER.debug("Could not infer proto class name for opcode {} ({})", opcode, opcodeName);
        }

        // Try obfuscated proto parsing as fallback
        if (ObfuscatedProtoParser.hasObfuscatedDefinition(opcode)) {
            LOGGER.debug("Trying obfuscated proto parsing for opcode {}", opcode);
            try {
                ObfuscatedProtoParser.ObfuscatedParseResult obfuscatedResult =
                    ObfuscatedProtoParser.parseObfuscatedMessage(opcode, payload);

                if (obfuscatedResult.parsedSuccessfully) {
                    LOGGER.info("Successfully parsed opcode {} with obfuscated proto {}", opcode, obfuscatedResult.messageName);
                    // Use obfuscated message name for better identification
                    return new ParsedProtoMessage(opcode, obfuscatedResult.messageName, "ObfuscatedProto", obfuscatedResult.getDisplayString());
                }
            } catch (Exception e) {
                LOGGER.debug("Obfuscated proto parsing failed for opcode {}: {}", opcode, e.getMessage());
            }
        }

        // If all parsing attempts fail, return raw data info
        LOGGER.debug("Returning raw data for opcode {} ({} bytes)", opcode, payload.length);
        return new ParsedProtoMessage(opcode, opcodeName, "Raw data", payload);
    }

    /**
     * Get or cache the parseFrom method for a protobuf class
     */
    private static Method getParseMethod(Class<?> messageClass) {
        return PARSE_METHOD_CACHE.computeIfAbsent(messageClass, clazz -> {
            try {
                return clazz.getMethod("parseFrom", byte[].class);
            } catch (NoSuchMethodException e) {
                LOGGER.debug("No parseFrom method found in class: {}", clazz.getSimpleName());
                return null;
            }
        });
    }

    /**
     * Get the opcode name for a given opcode
     */
    public static String getOpcodeName(int opcode) {
        // First try the regular opcode name cache
        String regularName = OPCODE_NAME_CACHE.get(opcode);
        if (regularName != null) {
            return regularName;
        }

        // Try obfuscated proto names as fallback
        String obfuscatedName = ObfuscatedProtoParser.getObfuscatedMessageName(opcode);
        if (obfuscatedName != null) {
            return obfuscatedName;
        }

        return "UNKNOWN_" + opcode;
    }

    /**
     * Check if an opcode is known
     */
    public static boolean isKnownOpcode(int opcode) {
        return OPCODE_NAME_CACHE.containsKey(opcode);
    }

    /**
     * Get all known opcodes
     */
    public static Map<Integer, String> getAllKnownOpcodes() {
        return new HashMap<>(OPCODE_NAME_CACHE);
    }

    /**
     * Container class for parsed proto message information
     */
    public static class ParsedProtoMessage {
        public final int opcode;
        public final String opcodeName;
        public final String messageClassName;
        public final Object message;
        public final byte[] rawData;

        public ParsedProtoMessage(int opcode, String opcodeName, String messageClassName, Object message) {
            this.opcode = opcode;
            this.opcodeName = opcodeName;
            this.messageClassName = messageClassName;
            this.message = message;
            this.rawData = (message instanceof byte[]) ? (byte[]) message : null;
        }

        /**
         * Get a string representation of the parsed message
         */
        public String getDisplayString() {
            if (message == null) {
                return messageClassName;
            }

            try {
                // For protobuf messages, use toString()
                return message.toString();
            } catch (Exception e) {
                return messageClassName + " (Error: " + e.getMessage() + ")";
            }
        }

        /**
         * Check if this is a successfully parsed protobuf message
         */
        public boolean isParsedSuccessfully() {
            return message != null && !(message instanceof byte[]);
        }
    }
}
