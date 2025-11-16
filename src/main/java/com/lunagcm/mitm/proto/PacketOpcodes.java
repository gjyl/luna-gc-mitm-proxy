package com.lunagcm.mitm.proto;

import java.util.HashSet;

public final class PacketOpcodes {
	// Empty
	public static final int NONE = 31313131;

	// Opcodes - LunaGC 6.1.0
    // Main
	public static final int EnterSceneDoneReq = 6496;
	public static final int EnterSceneDoneRsp = 29310;
	public static final int EnterScenePeerNotify = 3474;
	public static final int EnterSceneReadyReq = 25204;
	public static final int EnterSceneReadyRsp = 5211;
	public static final int GetPlayerTokenReq = 3956;
	public static final int GetPlayerTokenRsp = 22487;
	public static final int PlayerEnterSceneInfoNotify = 26925;
	public static final int PlayerEnterSceneNotify = 28362;
	public static final int PlayerLoginReq = 24917;
	public static final int PlayerLoginRsp = 5657;
	public static final int PingReq = 5781;
	public static final int PingRsp = 20923;
	public static final int PostEnterSceneReq = 22532;
	public static final int PostEnterSceneRsp = 9430;
	public static final int SceneInitFinishReq = 26028;
	public static final int SceneInitFinishRsp = 27061;

    // Scene/Map
    public static final int SceneEntityAppearNotify = 8017;
    public static final int GetSceneAreaReq = 21444;
	public static final int GetSceneAreaRsp = 6817;
	public static final int GetScenePointReq = 6824;
	public static final int GetScenePointRsp = 24580;
    public static final int PlayerWorldSceneInfoListNotify = 22456;
	public static final int ScenePlayerInfoNotify = 28187;
	public static final int SceneTeamUpdateNotify = 20284;
	public static final int SyncTeamEntityNotify = 1151;
	public static final int SyncScenePlayTeamEntityNotify = 21931;
	public static final int EnterWorldAreaReq = 7786;
	public static final int EnterWorldAreaRsp = 9671;
    public static final int GetMapAreaReq = 31313131;
    public static final int GetMapAreaRsp = 23041;
	public static final int MarkEntityInMinMapNotify = 27259;
	public static final int MarkMapReq = 4684;
	public static final int MarkMapRsp = 29236;
	public static final int SceneDataNotify = 4817;
	public static final int ServerTimeNotify = 8060;
	public static final int SceneTimeNotify = 5161;
	public static final int PlayerGameTimeNotify = 29374;

    // Movement/Position
    public static final int EntityForceSyncReq = 26065;
    public static final int EntityForceSyncRsp = 27086;
    public static final int CvtColorNotify = 14944;
    public static final int SceneEntityMoveNotify = 2176;
    public static final int SceneEntityDisappearNotify = 21403;
    public static final int EvtDoSkillSuccNotify = 1119;
    public static final int EvtDoSkillSuccNotify2 = 1164;
    public static final int SceneEntityDrownReq = 2838;
    public static final int SceneEntityDrownRsp = 26380;

    // Combat/Skills
    public static final int AbilityInvocationsNotify = 1150;
    public static final int ClientAbilityChangeNotify = 1129;
    public static final int ClientAbilityInitFinishNotify = 1100;
    public static final int EntityFightPropUpdateNotify = 1295;
    public static final int EntityFightPropChangeReasonNotify = 1210;
    public static final int CombatInvocationsNotify = 331;
    public static final int EvtEntityRenderersChangedNotify = 369;

    // Avatar/Character
    public static final int AvatarAddNotify = 1757;
    public static final int AvatarDelNotify = 1692;
    public static final int AvatarTeamUpdateNotify = 1665;
    public static final int AvatarChangeCostumeReq = 1650;
    public static final int AvatarChangeCostumeRsp = 1678;
    public static final int AvatarFlycloakChangeReq = 1651;
    public static final int AvatarFlycloakChangeRsp = 1679;
    public static final int AvatarChangeElementTypeReq = 1668;
    public static final int AvatarChangeElementTypeRsp = 1680;

    // Items/Inventory
    public static final int StoreItemChangeNotify = 683;
    public static final int StoreItemDelNotify = 680;
    public static final int AvatarEquipChangeNotify = 666;
    public static final int WearEquipReq = 641;
    public static final int WearEquipRsp = 689;
    public static final int TakeoffEquipReq = 642;
    public static final int TakeoffEquipRsp = 690;
    public static final int UseItemReq = 658;
    public static final int UseItemRsp = 693;

    // Quests
    public static final int QuestListNotify = 420;
    public static final int QuestListUpdateNotify = 446;
    public static final int QuestProgressUpdateNotify = 447;
    public static final int QuestDelNotify = 418;
    public static final int QuestGlobalVarNotify = 416;
    public static final int QuestUpdateQuestVarNotify = 424;
    public static final int QuestUpdateQuestVarRsp = 433;
    public static final int QuestTransmitReq = 448;
    public static final int QuestTransmitRsp = 445;

    // Gacha
    public static final int GetGachaInfoReq = 1534;
    public static final int GetGachaInfoRsp = 1560;
    public static final int DoGachaReq = 1535;
    public static final int DoGachaRsp = 1561;

    // Shop
    public static final int GetShopReq = 712;
    public static final int GetShopRsp = 721;
    public static final int BuyGoodsReq = 713;
    public static final int BuyGoodsRsp = 722;

    // Mail
    public static final int GetAllMailReq = 1408;
    public static final int GetAllMailRsp = 1419;
    public static final int ChangeMailStarNotify = 1409;
    public static final int ReadMailReq = 1412;
    public static final int ReadMailRsp = 1423;
    public static final int TakeMailAttachmentReq = 1413;
    public static final int TakeMailAttachmentRsp = 1424;

    // Union commands
    public static final int UnionCmdNotify = 3260;
    public static final int UnionCmdReq = 44;
    public static final int UnionCmdRsp = 45;

    // Additional commonly used packets
    public static final int ServerDisconnectClientNotify = 6969;
    public static final int WorldPlayerRTTNotify = 49;
    public static final int SetPlayerBornDataReq = 1754;
    public static final int SetPlayerBornDataRsp = 1761;
    public static final int DoSetPlayerBornDataReq = 1745;
    public static final int DoSetPlayerBornDataRsp = 1752;
    public static final int PlayerSetPauseReq = 1655;
    public static final int PlayerSetPauseRsp = 1662;

    // Common opcodes that appear frequently
    public static final int ActivityInfoNotify = 5164;
    public static final int ActivityScheduleInfoNotify = 2078;
    public static final int AddQuestContentProgressReq = 423;
    public static final int AddQuestContentProgressRsp = 432;

    // Loop packets (high frequency)
    private static final HashSet<Integer> LOOP_PACKETS = new HashSet<>();
    static {
        LOOP_PACKETS.add(PingReq);
        LOOP_PACKETS.add(PingRsp);
        LOOP_PACKETS.add(ServerTimeNotify);
        LOOP_PACKETS.add(SceneTimeNotify);
        LOOP_PACKETS.add(PlayerGameTimeNotify);
        LOOP_PACKETS.add(WorldPlayerRTTNotify);
        LOOP_PACKETS.add(UnionCmdNotify);
    }

    /**
     * Check if an opcode represents a high-frequency loop packet
     */
    public static boolean isLoopPacket(int opcode) {
        return LOOP_PACKETS.contains(opcode);
    }
}
