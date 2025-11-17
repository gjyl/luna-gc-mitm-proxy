package com.lunagcm.mitm;

import com.lunagcm.mitm.crypto.CryptoUtil;
import com.lunagcm.mitm.http.DispatchProxy;
import com.lunagcm.mitm.kcp.KcpGameProxy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LunaGCMitmProxy {
    private static final Logger LOGGER = LoggerFactory.getLogger(LunaGCMitmProxy.class);

    public static void main(String[] args) {
        try {
            // 1. Load cryptographic keys
            CryptoUtil.loadKeys();

            // 2. Start KCP Game Proxy first
            KcpGameProxy kcpProxy = new KcpGameProxy();

            // 3. Start HTTP Dispatch Proxy with KCP proxy reference for region mapping
            DispatchProxy httpProxy = new DispatchProxy(kcpProxy);
            httpProxy.start();

            LOGGER.info("LunaGC MITM Proxy started successfully with dynamic server configuration.");
            LOGGER.info("HTTP Dispatch Proxy listening on port {}", com.lunagcm.mitm.config.ProxyConfig.PROXY_DISPATCH_PORT);
            LOGGER.info("KCP Game Proxy listening on port {}", com.lunagcm.mitm.config.ProxyConfig.PROXY_GAME_PORT);

            // Keep the main thread alive
            Thread.currentThread().join();
        } catch (Exception e) {
            LOGGER.error("Failed to start LunaGC MITM Proxy: {}", e.getMessage(), e);
            System.exit(1);
        }
    }
}
