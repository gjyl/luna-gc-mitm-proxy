package com.lunagcm.mitm.kcp;

import com.lunagcm.mitm.config.ProxyConfig;
import com.lunagcm.mitm.crypto.CryptoUtil;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelOption;
import kcp.highway.KcpClient;
import kcp.highway.KcpClientOption;
import kcp.highway.KcpListener;
import kcp.highway.KcpServer;
import kcp.highway.Ukcp;
import kcp.highway.channel.KcpChannelConfig;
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

    private final KcpPacketHandler packetHandler = new KcpPacketHandler();
    private final KcpClient targetClient; // KCP client to the real game server

    public KcpGameProxy() {
        KcpChannelConfig channelConfig = new KcpChannelConfig();
        channelConfig.setUseConvChannel(true); // Must be true for conv_id based routing
        channelConfig.setAckNoDelay(false); // Can be adjusted for latency/throughput
        channelConfig.nodelay(true, 10, 2, true); // Similar to server's kcpInterval

        this.init(this, channelConfig, new InetSocketAddress(ProxyConfig.PROXY_LISTEN_ADDRESS, ProxyConfig.PROXY_GAME_PORT));

        // Initialize KCP client to connect to the actual game server
        KcpClientOption clientOption = new KcpClientOption();
        clientOption.setUseConvChannel(true);
        clientOption.setNodelay(true, 10, 2, true);

        targetClient = new KcpClient(null, clientOption); // Listener will be set per session
        LOGGER.info("KCP Game Proxy listening on {}:{}", ProxyConfig.PROXY_LISTEN_ADDRESS, ProxyConfig.PROXY_GAME_PORT);
        LOGGER.info("Forwarding KCP traffic to {}:{}", ProxyConfig.TARGET_GAME_HOST, ProxyConfig.TARGET_GAME_PORT);
    }

    @Override
    public void onConnected(Ukcp clientKcp) {
        LOGGER.info("[Proxy] Client {} connected (convId: {})", clientKcp.user().remoteAddress(), clientKcp.getConv());

        // For each new client, establish a new KCP connection to the real game server
        // This is tricky: KcpClient.connect is async and returns a Future.
        // We need to associate the clientKcp with the *eventual* serverKcp.
        // For simplicity, we'll establish the server connection immediately.
        // The conv_id for the server side will be assigned by the server.

        targetClient.connect(new InetSocketAddress(ProxyConfig.TARGET_GAME_HOST, ProxyConfig.TARGET_GAME_PORT), new KcpListener() {
            @Override
            public void onConnected(Ukcp serverKcp) {
                LOGGER.info("[Proxy] Connected to target server {}:{} (convId: {}) for client {}",
                        ProxyConfig.TARGET_GAME_HOST, ProxyConfig.TARGET_GAME_PORT, serverKcp.getConv(), clientKcp.user().remoteAddress());

                KcpSessionData sessionData = new KcpSessionData(clientKcp.getConv(), clientKcp, serverKcp);
                clientSessions.put(clientKcp.getConv(), sessionData);
                serverSessions.put(serverKcp.getConv(), sessionData); // Map server's conv_id back to session

                // Set KCP user for both sides so they know who they are connected to
                clientKcp.user().setUserData(sessionData);
                serverKcp.user().setUserData(sessionData);

                // Start update for serverKcp (important for KCP's internal timers)
                serverKcp.autoUpdate();
            }

            @Override
            public void handleReceive(ByteBuf buf, Ukcp serverKcp) {
                // Data from actual server to proxy
                KcpSessionData sessionData = (KcpSessionData) serverKcp.user().getUserData();
                if (sessionData == null) {
                    LOGGER.error("[Proxy -> Client] Received data from unknown server KCP (convId: {}). Dropping.", serverKcp.getConv());
                    buf.release();
                    return;
                }
                byte[] originalBytes = readByteBuf(buf); // Make a copy
                byte[] packetBytes = originalBytes.clone(); // Clone for XOR

                if (sessionData.encryptionActive) {
                    CryptoUtil.xor(packetBytes, sessionData.sessionXorKey);
                } else {
                    // During key exchange, dispatch key might be used, but GameServer uses specific seeds for token req/rsp
                    // For KCP, the token exchange happens before XOR encryption starts.
                    // However, GetPlayerTokenReq/Rsp themselves might be XORed with DISPATCH_KEY or default ENCRYPT_KEY
                    // If server.game.useXorEncryption is true *and* useUniquePacketKey is false, then default ENCRYPT_KEY is used.
                    // Given useUniquePacketKey is true, the initial token req/rsp are sent unencrypted (or using a known static key not unique to session).
                    // The doc says: "此阶段开始，所有通信使用会话独立XOR密钥加密". So, GetPlayerTokenReq/Rsp are likely unencrypted.
                    // If they *were* encrypted with DISPATCH_KEY, we'd apply that here:
                    // CryptoUtil.xor(packetBytes, CryptoUtil.DISPATCH_KEY);
                }

                // Parse and handle the packet from the server
                KcpPacketParser.ParsedKcpPacket parsedPacket = KcpPacketParser.parse(packetBytes, "Server", serverKcp.getConv(), sessionData);
                if (parsedPacket != null) {
                    packetHandler.handleServerPacket(parsedPacket, sessionData);
                }

                // Forward decrypted (or original) bytes to client
                ByteBuf forwardBuf = Unpooled.wrappedBuffer(originalBytes); // Send original (possibly encrypted) bytes to client
                // If we want to MITM and re-encrypt, we'd need to re-build the packet:
                // If encryption is active, originalBytes already contain the server's encryption.
                // We decrypt it to log, then re-encrypt it with the *same* sessionXorKey to send to client.
                // Since `CryptoUtil.xor` is symmetric, if we decrypt it, then re-xor it, it's back to original.
                // So, if we log the decrypted packetBytes, we send originalBytes to the client.
                sessionData.clientUkcp.write(forwardBuf);
            }

            @Override
            public void handleClose(Ukcp serverKcp) {
                LOGGER.warn("[Proxy] Connection to target server {}:{} (convId: {}) closed for client {}",
                        ProxyConfig.TARGET_GAME_HOST, ProxyConfig.TARGET_GAME_PORT, serverKcp.getConv(), clientKcp.user().remoteAddress());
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
        });
    }

    @Override
    public void handleReceive(ByteBuf buf, Ukcp clientKcp) {
        // Data from client to proxy
        KcpSessionData sessionData = clientSessions.get(clientKcp.getConv());
        if (sessionData == null) {
            LOGGER.error("[Proxy -> Server] Received data from unknown client KCP (convId: {}). Dropping.", clientKcp.getConv());
            buf.release();
            return;
        }

        byte[] originalBytes = readByteBuf(buf);
        byte[] packetBytes = originalBytes.clone(); // Clone for XOR

        if (sessionData.encryptionActive) {
            CryptoUtil.xor(packetBytes, sessionData.sessionXorKey);
        } else {
             // See notes in handleReceive from server.
             // If DISPATCH_KEY or ENCRYPT_KEY is used for initial KCP traffic, apply it here.
             // CryptoUtil.xor(packetBytes, CryptoUtil.DISPATCH_KEY);
        }

        // Parse and handle the packet from the client
        KcpPacketParser.ParsedKcpPacket parsedPacket = KcpPacketParser.parse(packetBytes, "Client", clientKcp.getConv(), sessionData);
        if (parsedPacket != null) {
            packetHandler.handleClientPacket(parsedPacket, sessionData);
        }

        // Forward original (possibly encrypted) bytes to server
        ByteBuf forwardBuf = Unpooled.wrappedBuffer(originalBytes);
        sessionData.serverUkcp.write(forwardBuf);
    }

    @Override
    public void handleClose(Ukcp clientKcp) {
        LOGGER.warn("[Proxy] Client {} disconnected (convId: {})", clientKcp.user().remoteAddress(), clientKcp.getConv());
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
        byte[] bytes = new byte[buf.readableBytes()];
        buf.readBytes(bytes);
        buf.release(); // Important to release ByteBuf
        return bytes;
    }
}
