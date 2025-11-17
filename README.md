# LunaGC MITM Proxy

A Man-in-the-Middle (MITM) proxy for LunaGC 6.1.0 game traffic analysis and interception. Now only for LunaGC, not for the official server.

**Notice:** Currently pause development.

## Example

A trans point unlock request inside Nod-Krai is parsed based on the LunaGC proto mapping:

```log
[Proxy] Client packet parsed successfully - calling handleClientPacket for opcode 27033
[Client -> Proxy] ConvId: -972394229842843878 Opcode: 27033 (UnlockTransPointReq) [PARSED]
[CLIENT-HEADER] Seq: 2214, SentMs: 1763302302565
[CLIENT-PAYLOAD] UnlockTransPointReq parsed successfully
[CLIENT-CONTENT] point_id: 1725
scene_id: 3
```

Another skill request:

```log
[Proxy] Client packet parsed successfully - calling handleClientPacket for opcode 21272
[Client -> Proxy] ConvId: -7299886638270519747 Opcode: 21272 (EvtDoSkillSuccNotify) [PARSED]
[CLIENT-HEADER] Seq: 150, SentMs: 1763371066958
[CLIENT-PAYLOAD] EvtDoSkillSuccNotify parsed successfully
[CLIENT-CONTENT] skill_id: 10871
caster_id: 4194311
forward {
  x: 0.3682099
  z: -0.9297427
}
forward_type: FORWARD_TYPE_ONLY_SERVER
```

Unmapped proto is parsed with obfuscated proto:

```log
[Proxy] Client packet parsed successfully - calling handleClientPacket for opcode 8736
[Client -> Proxy] ConvId: -7299886638270519747 Opcode: 8736 (JFMMPCMGOON) [PARSED]
[CLIENT-HEADER] Seq: 33, SentMs: 1763371058858
[CLIENT-PAYLOAD] ObfuscatedProto parsed successfully
[CLIENT-CONTENT] Obfuscated proto message: JFMMPCMGOON
  Field 0: GFPODLGIEDK [uint32, wire_type=0] = 7211402
Raw payload (5 bytes): 108A93B803

```

## Features

### ⚠️ **Current Limitations**

Proxy for official server not works.

1. **Official Server Region Selection Issues**: `query_cur_region` requests currently fail with server errors
   - Server returns `{"retcode":"-1", "msg":"system error"}`
   - Possible causes: Parameter verification on the server, but how to find out the root cause?
2. **Not support Official KCP session**: As the dispatch proxy not fixed for official server, the kcp session is unable to debug and verify.

### Implemented Features

#### HTTP Dispatch Proxy
- **Request Interception**: Intercepts and analyzes HTTP requests from LunaGC clients
- **Dynamic Forwarding**: Supports forwarding to original game servers based on `original_host` parameter from client
- **SSL/TLS Support**: Full HTTPS support with custom SSL context for all certificates
- **Monitoring Isolation**: Blocks telemetry and monitoring requests (`/log`, `/crash/dataUpload`, etc.)

#### KCP Game Proxy
- **Real-time Forwarding**: Handles KCP protocol game traffic between clients and servers
- **Session Management**: Maintains bidirectional client-server session mappings
- **Dynamic Server Configuration**: Automatically extracts and uses game server addresses

#### Protocol Analysis
- **Protobuf Parsing**: Supports both structured and obfuscated protobuf message analysis
- **Region Response Processing**: Intercepts and modifies `query_cur_region` responses

## 🏗️ Architecture

```
Client → HTTP Proxy (Port 8085) → Dispatch Servers
       ↓
Client → KCP Proxy (Port 22100) → Game Servers
```

### Core Components
- **DispatchProxy**: HTTP request handling and forwarding
- **KcpGameProxy**: KCP protocol traffic management
- **RegionProtoHandler**: Protobuf message processing
- **DynamicServerConfig**: Server address management
- **UrlExtractor**: URL parsing and parameter handling

## 📋 Requirements

- Java 17+
- Gradle 7.0+

## ⚙️ Configuration

### Build
```bash
gradle build
```

### Run
```bash
gradle run
```

### Key Configuration
Edit `src/main/resources/keys/` with required cryptographic keys:
- `dispatchKey.bin` / `dispatchSeed.bin` - Dispatch encryption
- `secretKey.bin` / `secretKeyBuffer.bin` - Base encryption keys
- `server_signing_private.pem` - RSA signing key
- `game_key_*` - Game server key pairs

### Proxy Ports
- **HTTP Dispatch**: `8085` (clients connect)
- **KCP Game**: `22100` (clients connect)

## 🔧 Development Notes

### Project Structure
```
src/main/java/com/lunagcm/mitm/
├── config/          # Configuration and constants
├── crypto/          # Cryptographic utilities
├── http/            # HTTP proxy implementation
├── kcp/             # KCP proxy implementation
├── proto/           # Protocol buffer handling
└── utils/           # Utility classes
```

### Key Classes
- `LunaGCMitmProxy`: Main application entry point
- `DispatchProxy`: HTTP request processing
- `KcpGameProxy`: KCP traffic management
- `RegionProtoHandler`: Protobuf message processing
- `DynamicServerConfig`: Server configuration management

### Logging
The proxy provides extensive debug logging for troubleshooting:
- URL construction and parameter extraction
- Request/response processing details
- Connection status and errors
- Protocol parsing information

## Disclaimer

This tool is for educational and research purposes only. It may interfere with normal game operation and could be detected by game servers. Use responsibly and at your own risk.
