package emu.grasscutter.net.packet;

import it.unimi.dsi.fastutil.ints.*;
import java.util.*;

// Note: This is a minimal version of PacketOpcodesUtils for LunaGC MITM Proxy
// Original Grasscutter dependencies removed (JsonUtils, GameConstants, Grasscutter logger)

public class PacketOpcodesUtils {
    public static final Set<Integer> LOOP_PACKETS =
            Set.of(
                    PacketOpcodes.PingReq,
                    PacketOpcodes.PingRsp,
                    //PacketOpcodes.WorldPlayerRTTNotify,
                    PacketOpcodes.UnionCmdNotify,
                    //PacketOpcodes.QueryPathReq,
                    //PacketOpcodes.QueryPathRsp,

                    // Satiation sends these every tick
                    PacketOpcodes.AbilityInvocationsNotify,
                    PacketOpcodes.CombatInvocationsNotify,
                    PacketOpcodes.WorldOwnerBlossomScheduleInfoNotify,
                    PacketOpcodes.PlayerTimeNotify,
                    PacketOpcodes.PlayerGameTimeNotify,
                    PacketOpcodes.AvatarPropNotify,
                    PacketOpcodes.AvatarSatiationDataNotify);
    private static final Int2ObjectMap<String> opcodeMap;

    static {
        opcodeMap = new Int2ObjectOpenHashMap<>();

        var fields = PacketOpcodes.class.getFields();
        for (var f : fields) {
            if (f.getType().equals(int.class)) {
                try {
                    opcodeMap.put(f.getInt(null), f.getName());
                } catch (Exception exception) {
                    exception.printStackTrace();
                }
            }
        }
    }

    public static String getOpcodeName(int opcode) {
        if (opcode <= 0) return "UNKNOWN";
        return opcodeMap.getOrDefault(opcode, "UNKNOWN");
    }

    // Removed dumpPacketIds method due to missing Grasscutter dependencies
    // This method is not needed for the LunaGC MITM Proxy functionality
}