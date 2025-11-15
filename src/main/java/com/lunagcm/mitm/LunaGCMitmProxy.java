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

            // 2. Start HTTP Dispatch Proxy
            DispatchProxy httpProxy = new DispatchProxy();
            httpProxy.start();

            // 3. Start KCP Game Proxy
            KcpGameProxy kcpProxy = new KcpGameProxy();
            kcpProxy.start();

            LOGGER.info("LunaGC MITM Proxy started successfully.");
            // Keep the main thread alive
            Thread.currentThread().join();
        } catch (Exception e) {
            LOGGER.error("Failed to start LunaGC MITM Proxy: {}", e.getMessage(), e);
            System.exit(1);
        }
    }
}
