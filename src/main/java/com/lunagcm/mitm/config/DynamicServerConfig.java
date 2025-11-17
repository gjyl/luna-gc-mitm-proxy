package com.lunagcm.mitm.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 动态服务器配置管理器
 * 用于存储和管理从query_cur_region响应中获取的真实游戏服务器地址
 */
public class DynamicServerConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger(DynamicServerConfig.class);
    private static final DynamicServerConfig INSTANCE = new DynamicServerConfig();

    /**
     * 服务器信息类
     */
    public static class ServerInfo {
        public final String host;
        public final int port;
        public final String regionName;
        public final long timestamp;

        public ServerInfo(String host, int port, String regionName) {
            this.host = host;
            this.port = port;
            this.regionName = regionName;
            this.timestamp = System.currentTimeMillis();
        }

        @Override
        public String toString() {
            return String.format("%s:%d (region: %s, age: %dms)", host, port, regionName,
                               System.currentTimeMillis() - timestamp);
        }

        /**
         * 检查配置是否过期（超过5分钟）
         */
        public boolean isExpired() {
            return (System.currentTimeMillis() - timestamp) > 5 * 60 * 1000;
        }
    }

    // 区域名称到服务器信息的映射
    private final ConcurrentHashMap<String, ServerInfo> regionServerMap = new ConcurrentHashMap<>();

    // 读写锁，用于线程安全操作
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    private DynamicServerConfig() {
        // 私有构造函数，单例模式
    }

    /**
     * 获取单例实例
     */
    public static DynamicServerConfig getInstance() {
        return INSTANCE;
    }

    /**
     * 添加或更新区域的服务器配置
     * @param regionName 区域名称
     * @param host 服务器主机地址
     * @param port 服务器端口
     */
    public void updateServerConfig(String regionName, String host, int port) {
        if (regionName == null || host == null) {
            LOGGER.warn("Cannot update server config with null regionName or host");
            return;
        }

        lock.writeLock().lock();
        try {
            ServerInfo oldInfo = regionServerMap.get(regionName);
            ServerInfo newInfo = new ServerInfo(host, port, regionName);

            regionServerMap.put(regionName, newInfo);

            if (oldInfo == null) {
                LOGGER.info("Added new server config for region '{}': {}", regionName, newInfo);
            } else {
                LOGGER.info("Updated server config for region '{}': {} -> {}",
                           regionName, oldInfo.toString(), newInfo.toString());
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * 获取区域的服务器配置
     * @param regionName 区域名称
     * @return 服务器信息，如果不存在则返回null
     */
    public ServerInfo getServerConfig(String regionName) {
        if (regionName == null) {
            return null;
        }

        lock.readLock().lock();
        try {
            ServerInfo info = regionServerMap.get(regionName);
            if (info != null && info.isExpired()) {
                LOGGER.debug("Server config for region '{}' is expired, removing it", regionName);
                // 异步清理过期配置
                lock.readLock().unlock();
                lock.writeLock().lock();
                try {
                    regionServerMap.remove(regionName);
                } finally {
                    lock.writeLock().unlock();
                    lock.readLock().lock();
                }
                return null;
            }
            return info;
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 获取区域的服务器配置，如果不存在或过期则返回默认配置
     * @param regionName 区域名称
     * @param defaultHost 默认主机地址
     * @param defaultPort 默认端口
     * @return 服务器信息
     */
    public ServerInfo getServerConfigOrDefault(String regionName, String defaultHost, int defaultPort) {
        ServerInfo info = getServerConfig(regionName);
        if (info != null) {
            return info;
        }

        LOGGER.debug("Using default server config for region '{}': {}:{}",
                    regionName, defaultHost, defaultPort);
        return new ServerInfo(defaultHost, defaultPort, "default");
    }

    /**
     * 清理过期的服务器配置
     */
    public void cleanupExpiredConfigs() {
        lock.writeLock().lock();
        try {
            int removedCount = 0;
            var iterator = regionServerMap.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                if (entry.getValue().isExpired()) {
                    LOGGER.debug("Removing expired server config for region '{}': {}",
                               entry.getKey(), entry.getValue().toString());
                    iterator.remove();
                    removedCount++;
                }
            }

            if (removedCount > 0) {
                LOGGER.info("Cleaned up {} expired server config(s)", removedCount);
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * 获取所有区域的服务器配置
     * @return 区域到服务器信息的映射副本
     */
    public ConcurrentHashMap<String, ServerInfo> getAllServerConfigs() {
        lock.readLock().lock();
        try {
            return new ConcurrentHashMap<>(regionServerMap);
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 清空所有服务器配置
     */
    public void clearAllConfigs() {
        lock.writeLock().lock();
        try {
            int count = regionServerMap.size();
            regionServerMap.clear();
            LOGGER.info("Cleared {} server config(s)", count);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * 检查是否存在指定区域的配置
     * @param regionName 区域名称
     * @return 是否存在配置
     */
    public boolean hasConfig(String regionName) {
        if (regionName == null) {
            return false;
        }

        lock.readLock().lock();
        try {
            ServerInfo info = regionServerMap.get(regionName);
            return info != null && !info.isExpired();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 获取配置数量
     * @return 有效配置的数量
     */
    public int getConfigCount() {
        lock.readLock().lock();
        try {
            int count = 0;
            for (ServerInfo info : regionServerMap.values()) {
                if (!info.isExpired()) {
                    count++;
                }
            }
            return count;
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 打印所有服务器配置信息
     */
    public void logAllConfigs() {
        lock.readLock().lock();
        try {
            if (regionServerMap.isEmpty()) {
                LOGGER.info("No dynamic server configs available");
                return;
            }

            LOGGER.info("Current dynamic server configs ({} total):", regionServerMap.size());
            for (var entry : regionServerMap.entrySet()) {
                String status = entry.getValue().isExpired() ? " (EXPIRED)" : "";
                LOGGER.info("  Region '{}': {}{}", entry.getKey(), entry.getValue().toString(), status);
            }
        } finally {
            lock.readLock().unlock();
        }
    }
}