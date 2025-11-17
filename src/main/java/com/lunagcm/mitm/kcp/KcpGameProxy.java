package com.lunagcm.mitm.kcp;

import com.lunagcm.mitm.config.ProxyConfig;
import com.lunagcm.mitm.config.DynamicServerConfig;
import com.lunagcm.mitm.crypto.CryptoUtil;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelOption;
import kcp.highway.KcpClient;
import kcp.highway.KcpListener;
import kcp.highway.KcpServer;
import kcp.highway.Ukcp;
import kcp.highway.ChannelConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.concurrent.ConcurrentHashMap;

public class KcpGameProxy extends KcpServer implements KcpListener {
    private static final Logger LOGGER = LoggerFactory.getLogger(KcpGameProxy.class);

    // Maps client's conv_id to KcpSessionData
    private final ConcurrentHashMap<Long, KcpSessionData> clientSessions = new ConcurrentHashMap<>();
    // Maps server's conv_id to KcpSessionData for reverse lookup
    private final ConcurrentHashMap<Long, KcpSessionData> serverSessions = new ConcurrentHashMap<>();

    // Maps client address to region name for KCP connections
    private final ConcurrentHashMap<String, String> clientRegionMap = new ConcurrentHashMap<>();

    // Dynamic server configuration manager
    private final DynamicServerConfig dynamicConfig = DynamicServerConfig.getInstance();

    private final KcpPacketHandler packetHandler = new KcpPacketHandler();

    /**
     * 获取目标游戏服务器地址
     * @param clientAddress 客户端地址
     * @return 服务器信息对象
     */
    private DynamicServerConfig.ServerInfo getTargetGameServer(String clientAddress) {
        // 尝试从客户端区域映射中获取区域名称
        String regionName = clientRegionMap.get(clientAddress);

        if (regionName != null) {
            DynamicServerConfig.ServerInfo dynamicServerInfo = dynamicConfig.getServerConfig(regionName);
            if (dynamicServerInfo != null) {
                LOGGER.info("Using dynamic server config for client {} (region '{}'): {}:{}",
                           clientAddress, regionName, dynamicServerInfo.host, dynamicServerInfo.port);
                return dynamicServerInfo;
            } else {
                LOGGER.warn("No dynamic config found for region '{}' for client {}, using default", regionName, clientAddress);
            }
        } else {
            LOGGER.debug("No region mapping found for client {}, trying available configs", clientAddress);

            // 如果没有区域映射，尝试使用任何可用的动态配置
            var allConfigs = dynamicConfig.getAllServerConfigs();
            if (!allConfigs.isEmpty()) {
                // 使用第一个可用的配置
                var firstConfig = allConfigs.values().iterator().next();
                LOGGER.info("Using first available dynamic server config for client {}: {}:{}",
                           clientAddress, firstConfig.host, firstConfig.port);
                return firstConfig;
            }
        }

        // 回退到默认配置
        LOGGER.info("Using default server config for client {}: {}:{}",
                   clientAddress, ProxyConfig.TARGET_GAME_HOST, ProxyConfig.TARGET_GAME_PORT);
        return new DynamicServerConfig.ServerInfo(
                ProxyConfig.TARGET_GAME_HOST,
                ProxyConfig.TARGET_GAME_PORT,
                "default");
    }

    /**
     * 注册客户端的区域映射
     * @param clientAddress 客户端地址
     * @param regionName 区域名称
     */
    public void registerClientRegion(String clientAddress, String regionName) {
        if (clientAddress != null && regionName != null && !regionName.isEmpty()) {
            String oldRegion = clientRegionMap.put(clientAddress, regionName);
            if (oldRegion == null) {
                LOGGER.info("Registered region '{}' for client {}", regionName, clientAddress);
            } else if (!oldRegion.equals(regionName)) {
                LOGGER.info("Updated region mapping for client {}: {} -> {}", clientAddress, oldRegion, regionName);
            }
        }
    }

    public KcpGameProxy() {
        ChannelConfig channelConfig = new ChannelConfig();
        // Optimized for local proxy scenario
        channelConfig.setUseConvChannel(true);
        channelConfig.setAckNoDelay(true); // Enable immediate ACK for local connections
        channelConfig.nodelay(true, 5, 2, true); // Reduce interval to 5ms for local connections
        channelConfig.setMtu(1400);
        channelConfig.setSndwnd(128); // Reduce window size for local connections
        channelConfig.setRcvwnd(128); // Reduce window size for local connections
        channelConfig.setTimeoutMillis(10 * 1000); // Reduce timeout to 10s for local connections

        this.init(this, channelConfig, new InetSocketAddress(ProxyConfig.PROXY_LISTEN_ADDRESS, ProxyConfig.PROXY_GAME_PORT));

        LOGGER.info("KCP Game Proxy listening on {}:{}", ProxyConfig.PROXY_LISTEN_ADDRESS, ProxyConfig.PROXY_GAME_PORT);
        LOGGER.info("Forwarding KCP traffic to {}:{}", ProxyConfig.TARGET_GAME_HOST, ProxyConfig.TARGET_GAME_PORT);
    }

    @Override
    public void onConnected(Ukcp clientKcp) {
        String clientAddress = clientKcp.user().getRemoteAddress().toString();
        LOGGER.info("[Proxy] Client {} connected (convId: {})", clientAddress, clientKcp.getConv());

        // Get target game server dynamically
        DynamicServerConfig.ServerInfo targetServer = getTargetGameServer(clientAddress);

        // Create a placeholder session data immediately to handle early client packets
        KcpSessionData sessionData = new KcpSessionData(clientKcp.getConv(), clientKcp, null);
        clientSessions.put(clientKcp.getConv(), sessionData);

        // Create ChannelConfig for the target server connection - optimized for local proxy
        ChannelConfig serverChannelConfig = new ChannelConfig();
        serverChannelConfig.setUseConvChannel(true);
        serverChannelConfig.setAckNoDelay(true); // Enable immediate ACK for local connections
        serverChannelConfig.nodelay(true, 5, 2, true); // Reduce interval to 5ms for local connections
        serverChannelConfig.setMtu(1400);
        serverChannelConfig.setSndwnd(128); // Reduce window size for local connections
        serverChannelConfig.setRcvwnd(128); // Reduce window size for local connections
        serverChannelConfig.setTimeoutMillis(10 * 1000); // Reduce timeout to 10s for local connections

        // Create listener for server-side events
        KcpListener serverListener = new KcpListener() {
            @Override
            public void onConnected(Ukcp serverKcp) {
                LOGGER.info("[Proxy] Connected to target server {}:{} (convId: {}) for client {}",
                        targetServer.host, targetServer.port, serverKcp.getConv(), clientAddress);

                // Update the session data with the server connection
                sessionData.setServerUkcp(serverKcp);
                serverSessions.put(serverKcp.getConv(), sessionData); // Map server's conv_id back to session

                // Process any pending client packets that arrived before server was ready
                if (sessionData.pendingPackets != null && !sessionData.pendingPackets.isEmpty()) {
                    LOGGER.info("[Proxy] Processing {} pending packets for client {}",
                              sessionData.pendingPackets.size(), clientKcp.getConv());
                    for (byte[] pendingPacket : sessionData.pendingPackets) {
                        // Forward pending packets to server
                        ByteBuf forwardBuf = Unpooled.wrappedBuffer(pendingPacket);
                        serverKcp.write(forwardBuf);
                    }
                    sessionData.pendingPackets.clear();
                }
            }

            @Override
            public void handleReceive(ByteBuf buf, Ukcp serverKcp) {
                // Data from actual server to proxy - this is raw application data that needs to be forwarded
                KcpSessionData sessionData = serverSessions.get(serverKcp.getConv());
                if (sessionData == null) {
                    LOGGER.error("[Proxy -> Client] Received data from unknown server KCP (convId: {}). Dropping.", serverKcp.getConv());
                    // Don't release buf - let KCP library manage it
                    return;
                }

                // Read the application data from KCP layer
                byte[] originalBytes = readByteBuf(buf);

                // Parse and analyze the packet
                try {
                    KcpPacketParser.ParsedKcpPacket parsedPacket = KcpPacketParser.parse(
                        originalBytes, "SERVER", serverKcp.getConv(), sessionData);

                    if (parsedPacket != null) {
                        LOGGER.info("[Proxy] Server packet parsed successfully - calling handleServerPacket for opcode {}", parsedPacket.opcode);
                        // Handle the parsed packet
                        packetHandler.handleServerPacket(parsedPacket, sessionData);
                    } else {
                        LOGGER.debug("[Proxy] Server packet parsing returned null for {} bytes", originalBytes.length);
                    }
                } catch (Exception e) {
                    LOGGER.debug("[Proxy] Failed to parse server packet: {}", e.getMessage());
                }

                LOGGER.info("[Proxy] Received {} bytes from server {} (convId: {})",
                            originalBytes.length, serverKcp.getConv(), serverKcp.getConv());

                // Forward raw bytes to client - let the client handle packet parsing
                LOGGER.info("[Proxy] Forwarding {} bytes from server {} to client (convId: {})",
                            originalBytes.length, serverKcp.getConv(), sessionData.clientConvId);
                ByteBuf forwardBuf = Unpooled.wrappedBuffer(originalBytes);
                sessionData.clientUkcp.write(forwardBuf);
            }

            @Override
            public void handleClose(Ukcp serverKcp) {
                LOGGER.warn("[Proxy] Connection to target server {}:{} (convId: {}) closed for client {}",
                        targetServer.host, targetServer.port, serverKcp.getConv(), clientAddress);
                KcpSessionData sessionData = serverSessions.remove(serverKcp.getConv());
                if (sessionData != null) {
                    clientSessions.remove(sessionData.clientConvId);
                    sessionData.clientUkcp.close(); // Close client side too
                }
            }

            @Override
            public void handleException(Throwable ex, Ukcp serverKcp) {
                LOGGER.error("[Proxy] Exception in server-side KCP for convId {}: {}", serverKcp.getConv(), ex.getMessage(), ex);
            }
        };

        // Create a new KCP client for this specific client connection
        KcpClient serverClient = new KcpClient();

        // Initialize the client with configuration and listener
        serverClient.init(serverChannelConfig, serverListener);

        // Connect to the target server
        serverClient.connect(new InetSocketAddress(targetServer.host, targetServer.port),
                           serverChannelConfig);
    }

    @Override
    public void handleReceive(ByteBuf buf, Ukcp clientKcp) {
        // Data from client to proxy - this is raw application data that needs to be forwarded
        KcpSessionData sessionData = clientSessions.get(clientKcp.getConv());
        if (sessionData == null) {
            LOGGER.error("[Proxy -> Server] Received data from unknown client KCP (convId: {}). Dropping.", clientKcp.getConv());
            // Don't release buf - let KCP library manage it
            return;
        }

        // Read the application data from KCP layer
        byte[] originalBytes = readByteBuf(buf);

        // Parse and analyze the packet
        try {
            KcpPacketParser.ParsedKcpPacket parsedPacket = KcpPacketParser.parse(
                originalBytes, "CLIENT", clientKcp.getConv(), sessionData);

            if (parsedPacket != null) {
                LOGGER.info("[Proxy] Client packet parsed successfully - calling handleClientPacket for opcode {}", parsedPacket.opcode);
                // Handle the parsed packet
                packetHandler.handleClientPacket(parsedPacket, sessionData);
            } else {
                LOGGER.debug("[Proxy] Client packet parsing returned null for {} bytes", originalBytes.length);
            }
        } catch (Exception e) {
            LOGGER.debug("[Proxy] Failed to parse client packet: {}", e.getMessage());
        }

        LOGGER.info("[Proxy] Received {} bytes from client {} (convId: {})",
                    originalBytes.length, clientKcp.getConv(), clientKcp.getConv());

        // Check if server connection is ready
        if (sessionData.serverUkcp == null) {
            LOGGER.info("[Proxy] Server connection not ready for client {}, queuing packet (convId: {}, size: {})",
                       clientKcp.getConv(), clientKcp.getConv(), originalBytes.length);
            // Initialize pending packets list if needed
            if (sessionData.pendingPackets == null) {
                sessionData.pendingPackets = new java.util.ArrayList<>();
            }
            // Store the packet for later forwarding
            sessionData.pendingPackets.add(originalBytes);
            return;
        }

        // Forward raw bytes to server - let the server handle packet parsing
        LOGGER.info("[Proxy] Forwarding {} bytes from client {} to server (convId: {})",
                    originalBytes.length, clientKcp.getConv(), sessionData.proxyToServerConvId);
        ByteBuf forwardBuf = Unpooled.wrappedBuffer(originalBytes);
        sessionData.serverUkcp.write(forwardBuf);
    }

    @Override
    public void handleClose(Ukcp clientKcp) {
        LOGGER.warn("[Proxy] Client {} disconnected (convId: {})", clientKcp.user().getRemoteAddress().toString(), clientKcp.getConv());
        KcpSessionData sessionData = clientSessions.remove(clientKcp.getConv());
        if (sessionData != null) {
            serverSessions.remove(sessionData.serverUkcp.getConv());
            sessionData.serverUkcp.close(); // Close server side too
        }
    }

    @Override
    public void handleException(Throwable ex, Ukcp clientKcp) {
        LOGGER.error("[Proxy] Exception in client-side KCP for convId {}: {}", clientKcp.getConv(), ex.getMessage(), ex);
    }

    private byte[] readByteBuf(ByteBuf buf) {
        // Don't release the ByteBuf here - let the KCP library manage it
        // Just make a copy of the data
        byte[] bytes = new byte[buf.readableBytes()];
        buf.readBytes(bytes);
        return bytes;
    }
}
