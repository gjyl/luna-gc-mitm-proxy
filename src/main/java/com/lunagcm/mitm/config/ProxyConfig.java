package com.lunagcm.mitm.config;

public class ProxyConfig {
    // 真实的 LunaGC 服务器地址
    public static final String TARGET_DISPATCH_HOST = "127.0.0.1"; // 假设在本地运行
    public static final int TARGET_DISPATCH_PORT = 8088;
    public static final String TARGET_GAME_HOST = "127.0.0.1"; // 假设在本地运行
    public static final int TARGET_GAME_PORT = 22101;

    // 代理监听地址和端口
    public static final String PROXY_LISTEN_ADDRESS = "0.0.0.0";
    public static final int PROXY_DISPATCH_PORT = 8085; // 客户端连接到这个端口
    public static final int PROXY_GAME_PORT = 22100; // 客户端连接到这个端口

    // HTTPS 配置
    public static final boolean TARGET_DISPATCH_HTTPS = true; // 目标 dispatch 是否使用 HTTPS

    // 密钥文件路径 (相对于 resources 目录)
    public static final String KEY_PATH_DISPATCH_KEY = "/keys/dispatchKey.bin";
    public static final String KEY_PATH_DISPATCH_SEED = "/keys/dispatchSeed.bin";
    public static final String KEY_PATH_ENCRYPT_KEY = "/keys/secretKey.bin";
    public static final String KEY_PATH_ENCRYPT_SEED_BUFFER = "/keys/secretKeyBuffer.bin";
    public static final String KEY_PATH_SIGNING_KEY = "/keys/server_signing_private.pem"; // 使用 PKCS#8 格式
    public static final String KEY_PATH_GAME_KEYS_DIR = "/keys"; // PKCS#8 游戏密钥在根目录
}
