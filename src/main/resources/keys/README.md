# PKCS#8 格式密钥文件清单

本目录包含所有转换为 PKCS#8 标准格式的密钥文件，便于统一核对和使用。

## 客户端密钥

### client_server_public.pem
- **来源**: client_keys/server_public_key.bin (转换而来)
- **格式**: PKCS#8 公钥 (BEGIN PUBLIC KEY)
- **用途**: 客户端验证服务端公钥

### client_sdk_public.pem
- **来源**: 已是PKCS#8格式
- **格式**: PKCS#8 公钥 (BEGIN PUBLIC KEY)
- **用途**: SDK相关公钥操作

## 服务端密钥

### server_signing_private.pem
- **来源**: src/main/resources/keys/SigningKey.der
- **格式**: PKCS#8 私钥 (BEGIN PRIVATE KEY)
- **用途**: 服务端签名私钥

### server_signing_public.pem
- **来源**: 已存在的公钥
- **格式**: PKCS#8 公钥 (BEGIN PUBLIC KEY)
- **用途**: 服务端签名公钥验证

### server_keystore_private.pem
- **来源**: keystore_private.pem (提取纯密钥)
- **格式**: PKCS#8 私钥 (BEGIN PRIVATE KEY)
- **用途**: 密钥库私钥

### server_auth_private.pem
- **来源**: 已是PKCS#8格式
- **格式**: PKCS#8 私钥 (BEGIN PRIVATE KEY)
- **用途**: 认证私钥

### server_auth_public.pem
- **来源**: 已存在的公钥
- **格式**: PKCS#8 公钥 (BEGIN PUBLIC KEY)
- **用途**: 认证公钥验证

## 游戏密钥

### game_key_2_private.pem / game_key_2_public.pem
- **来源**: game_key_2相关密钥
- **格式**: PKCS#8 私钥/公钥对
- **用途**: 游戏2号密钥

### game_key_3_private.pem / game_key_3_public.pem
- **来源**: game_key_3相关密钥
- **格式**: PKCS#8 私钥/公钥对
- **用途**: 游戏3号密钥

### game_key_4_private.pem / game_key_4_public.pem
- **来源**: game_key_4相关密钥
- **格式**: PKCS#8 私钥/公钥对
- **用途**: 游戏4号密钥

### game_key_5_private.pem / game_key_5_public.pem
- **来源**: game_key_5相关密钥
- **格式**: PKCS#8 私钥/公钥对
- **用途**: 游戏5号密钥

## 格式说明

- **PKCS#8 公钥**: `-----BEGIN PUBLIC KEY-----`
- **PKCS#8 私钥**: `-----BEGIN PRIVATE KEY-----`
- **传统PKCS#1 公钥**: `-----BEGIN RSA PUBLIC KEY-----`
- **传统PKCS#1 私钥**: `-----BEGIN RSA PRIVATE KEY-----`

## 核对说明

所有密钥现在都使用统一的PKCS#8格式，可以通过以下方式验证密钥对的匹配性：

```bash
# 验证私钥和公钥是否匹配
openssl pkey -in private_key.pem -pubout -out test_pub.pem
diff test_pub.pem public_key.pem
```

## 注意事项

- 所有PKCS#8格式密钥都可以用现代OpenSSL命令直接处理
- 对称密钥(dispatchKey_symmetric.pem)保持原有格式，因为不适用PKCS#8
- 原始密钥文件仍保留在converted_keys目录中作为备份