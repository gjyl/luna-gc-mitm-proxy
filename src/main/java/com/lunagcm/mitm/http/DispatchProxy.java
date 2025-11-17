package com.lunagcm.mitm.http;

import com.lunagcm.mitm.config.ProxyConfig;
import com.lunagcm.mitm.crypto.CryptoUtil;
import com.lunagcm.mitm.proto.RegionProtoHandler;
import com.lunagcm.mitm.kcp.KcpGameProxy;
import com.lunagcm.mitm.utils.UrlExtractor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public class DispatchProxy implements Runnable {
    private static final Logger LOGGER = LoggerFactory.getLogger(DispatchProxy.class);
    private ServerSocket serverSocket;
    private final HttpClient httpClient;

    // Reference to KCP Game Proxy for region mapping
    private KcpGameProxy kcpGameProxy;

    public DispatchProxy() {
        this(null);
    }

    public DispatchProxy(KcpGameProxy kcpGameProxy) {
        try {
            this.kcpGameProxy = kcpGameProxy;

            // Create a trust-all SSL context for MITM purposes
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, new TrustManager[]{
                new X509TrustManager() {
                    public X509Certificate[] getAcceptedIssuers() { return null; }
                    public void checkClientTrusted(X509Certificate[] certs, String authType) { }
                    public void checkServerTrusted(X509Certificate[] certs, String authType) { }
                }
            }, new SecureRandom());

            // Disable hostname verification for HTTPS connections
            javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier((hostname, session) -> true);

            this.httpClient = HttpClient.newBuilder()
                .sslContext(sslContext)
                .connectTimeout(java.time.Duration.ofSeconds(30))
                .build();
        } catch (NoSuchAlgorithmException | KeyManagementException e) {
            throw new RuntimeException("Failed to initialize HTTPS HttpClient", e);
        }
    }

    // HTTP status text mapping
    private static final Map<Integer, String> STATUS_TEXTS = new HashMap<>();
    static {
        STATUS_TEXTS.put(200, "OK");
        STATUS_TEXTS.put(201, "Created");
        STATUS_TEXTS.put(204, "No Content");
        STATUS_TEXTS.put(302, "Found");
        STATUS_TEXTS.put(400, "Bad Request");
        STATUS_TEXTS.put(401, "Unauthorized");
        STATUS_TEXTS.put(403, "Forbidden");
        STATUS_TEXTS.put(404, "Not Found");
        STATUS_TEXTS.put(500, "Internal Server Error");
        STATUS_TEXTS.put(502, "Bad Gateway");
        STATUS_TEXTS.put(503, "Service Unavailable");
    }

    private static String getStatusText(int statusCode) {
        return STATUS_TEXTS.getOrDefault(statusCode, "Unknown");
    }

    /**
     * Checks if a header name is restricted by Java HttpClient.
     * Java HttpClient doesn't allow setting certain headers for security reasons.
     */
    private static boolean isRestrictedHeader(String headerName) {
        if (headerName == null) return true;

        String lowerName = headerName.toLowerCase();
        return switch (lowerName) {
            case "host", "connection", "content-length", "expect", "upgrade",
                 "via", "warning", "transfer-encoding", "te", "trailer",
                 "proxy-authorization", "proxy-connection", "max-forwards",
                 "origin", "referer", "cookie", "set-cookie", "authorization",
                 "proxy-authenticate", "www-authenticate", "authentication-info" -> true;
            default -> false;
        };
    }

    public void start() throws IOException {
        serverSocket = new ServerSocket(ProxyConfig.PROXY_DISPATCH_PORT);
        LOGGER.info("HTTP Dispatch Proxy listening on {}:{}", ProxyConfig.PROXY_LISTEN_ADDRESS, ProxyConfig.PROXY_DISPATCH_PORT);
        new Thread(this).start(); // Start in a new thread
    }

    @Override
    public void run() {
        while (!serverSocket.isClosed()) {
            try {
                Socket clientSocket = serverSocket.accept();
                new Thread(() -> handleClient(clientSocket)).start();
            } catch (IOException e) {
                LOGGER.error("Error accepting client connection in HTTP proxy: {}", e.getMessage());
            }
        }
    }

    private void handleClient(Socket clientSocket) {
        try (InputStream clientIn = clientSocket.getInputStream();
             OutputStream clientOut = clientSocket.getOutputStream()) {

            // Read HTTP request properly - read headers and body
            ByteArrayOutputStream fullRequestBytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            boolean headersComplete = false;
            StringBuilder headerBuilder = new StringBuilder();
            int contentLength = 0;
            boolean isChunked = false;

            int totalBytesRead = 0;
            while (!headersComplete) {
                int bytesRead = clientIn.read(buffer);
                if (bytesRead == -1) {
                    LOGGER.warn("Client disconnected unexpectedly");
                    return;
                }
                totalBytesRead += bytesRead;
                fullRequestBytes.write(buffer, 0, bytesRead);

                String chunk = new String(buffer, 0, bytesRead, StandardCharsets.UTF_8);
                headerBuilder.append(chunk);

                // Check for end of headers
                if (headerBuilder.toString().contains("\r\n\r\n")) {
                    headersComplete = true;

                    // Parse Content-Length from headers
                    String headersSection = headerBuilder.toString();
                    String[] headerLines = headersSection.split("\n");
                    for (String headerLine : headerLines) {
                        if (headerLine.toLowerCase().startsWith("content-length:")) {
                            try {
                                contentLength = Integer.parseInt(headerLine.split(":", 2)[1].trim());
                            } catch (Exception e) {
                                LOGGER.warn("Failed to parse Content-Length: {}", headerLine);
                            }
                        } else if (headerLine.toLowerCase().startsWith("transfer-encoding:") &&
                                  headerLine.toLowerCase().contains("chunked")) {
                            isChunked = true;
                        }
                    }
                }
                // Prevent reading too much header data
                if (totalBytesRead > 8192) {
                    LOGGER.error("HTTP headers too large (>8KB)");
                    return;
                }
            }

            // Read the body if there is content to read
            if (contentLength > 0 || isChunked) {
                if (contentLength > 0) {
                    // Read exact content length
                    int headersEndIndex = headerBuilder.toString().indexOf("\r\n\r\n");
                    int bodyBytesRead = totalBytesRead - (headersEndIndex + 4);

                    while (bodyBytesRead < contentLength) {
                        int bytesRead = clientIn.read(buffer);
                        if (bytesRead == -1) {
                            LOGGER.warn("Client disconnected while reading body");
                            return;
                        }
                        fullRequestBytes.write(buffer, 0, bytesRead);
                        totalBytesRead += bytesRead;
                        bodyBytesRead += bytesRead;

                        if (totalBytesRead > 8192 + contentLength) {
                            LOGGER.error("HTTP request too large (>8KB + body)");
                            return;
                        }
                    }
                } else if (isChunked) {
                    // For chunked encoding, read until 0-length chunk
                    // Simplified chunked reading - read until we see 0\r\n\r\n
                    boolean chunkEndFound = false;
                    while (!chunkEndFound) {
                        int bytesRead = clientIn.read(buffer);
                        if (bytesRead == -1) break;
                        fullRequestBytes.write(buffer, 0, bytesRead);
                        totalBytesRead += bytesRead;

                        String chunkData = new String(buffer, 0, bytesRead, StandardCharsets.UTF_8);
                        if (chunkData.contains("0\r\n\r\n")) {
                            chunkEndFound = true;
                        }

                        if (totalBytesRead > 16384) { // Larger limit for chunked
                            LOGGER.error("Chunked HTTP request too large (>16KB)");
                            return;
                        }
                    }
                }
            }

            String fullRequest = fullRequestBytes.toString(StandardCharsets.UTF_8.name());

            if (fullRequest.isEmpty()) {
                LOGGER.warn("Empty HTTP request received");
                return;
            }

            LOGGER.debug("Complete HTTP request received, total bytes: {}", totalBytesRead);

            // Split headers and body
            String[] requestParts = fullRequest.split("\r\n\r\n", 2);
            String headersSection = requestParts[0];
            String body = requestParts.length > 1 ? requestParts[1] : "";

            String[] headerLines = headersSection.split("\n");
            String requestLine = headerLines[0].trim();

            LOGGER.debug("Full request headers: {}", headersSection);

            // Simple HTTP request parsing - handle both GET and POST
            Pattern getPattern = Pattern.compile("GET\\s+(.+)\\s+HTTP/1\\.1", Pattern.CASE_INSENSITIVE);
            Pattern postPattern = Pattern.compile("POST\\s+(.+)\\s+HTTP/1\\.1", Pattern.CASE_INSENSITIVE);

            Matcher getMatcher = getPattern.matcher(requestLine);
            Matcher postMatcher = postPattern.matcher(requestLine);

            LOGGER.debug("GET pattern matches: {}", getMatcher.matches());
            LOGGER.debug("POST pattern matches: {}", postMatcher.matches());

            String path;
            String queryString = null;
            boolean isGetRequest = false;
            boolean isPostRequest = false;

            if (getMatcher.matches()) {
                String fullPath = getMatcher.group(1);
                // 分离路径和查询字符串
                int queryIndex = fullPath.indexOf('?');
                if (queryIndex > 0) {
                    path = fullPath.substring(0, queryIndex);
                    queryString = fullPath.substring(queryIndex + 1);
                } else {
                    path = fullPath;
                }
                isGetRequest = true;
                LOGGER.debug("Parsed GET path: {}, query: {}", path, queryString);
            } else if (postMatcher.matches()) {
                String fullPath = postMatcher.group(1);
                // 分离路径和查询字符串
                int queryIndex = fullPath.indexOf('?');
                if (queryIndex > 0) {
                    path = fullPath.substring(0, queryIndex);
                    queryString = fullPath.substring(queryIndex + 1);
                } else {
                    path = fullPath;
                }
                isPostRequest = true;
                LOGGER.debug("Parsed POST path: {}, query: {}", path, queryString);
            } else {
                LOGGER.warn("Unhandled HTTP request: [{}]", requestLine);
                return;
            }

            // 输出请求体内容（截断过长的内容）
            String logBody = body;
            if (logBody != null && logBody.length() > 200) {
                logBody = body.substring(0, 200) + "... (truncated, total " + body.length() + " bytes)";
            }
            LOGGER.debug("Request body: [{}]", logBody);
            LOGGER.debug("Request line: [{}]", requestLine);

            // 输出重要请求信息（在解析完成后）
            String requestMethod = isGetRequest ? "GET" : "POST";
            LOGGER.info("HTTP Request - Method: {}, Path: {}, Query: {}, Body length: {} bytes, From: {}",
                      requestMethod,
                      path,
                      queryString,
                      body != null ? body.length() : 0,
                      clientSocket.getInetAddress());

            // 检查是否为需要隔离的监控路径（在发送请求之前检查）
            if (ProxyConfig.ENABLE_MONITORING_PATH_ISOLATION && isIsolatedMonitoringPath(path)) {
                LOGGER.info("Isolated monitoring request blocked: {} from {}", path, clientSocket.getInetAddress());

                // 返回模拟的成功响应，避免客户端重试
                String mockResponse = createMockMonitoringResponse(path);
                if (mockResponse != null) {
                    // Write mock response back to client
                    String statusLine = "HTTP/1.1 200 OK\r\n";
                    clientOut.write(statusLine.getBytes(StandardCharsets.UTF_8));
                    clientOut.write("Content-Type: application/json\r\n".getBytes(StandardCharsets.UTF_8));
                    clientOut.write(String.format("Content-Length: %d\r\n", mockResponse.getBytes(StandardCharsets.UTF_8).length).getBytes(StandardCharsets.UTF_8));
                    clientOut.write("Connection: close\r\n".getBytes(StandardCharsets.UTF_8));
                    clientOut.write("\r\n".getBytes(StandardCharsets.UTF_8));
                    clientOut.write(mockResponse.getBytes(StandardCharsets.UTF_8));
                    clientOut.flush();

                    LOGGER.debug("Sent mock response for isolated path: {}", path);
                }
                return;
            }

            // 构建目标URI，支持原始主机转发
            URI targetUri = UrlExtractor.buildTargetUri(path, queryString);

            HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(targetUri);
            // Reconstruct request headers (skip restricted headers)
            // Skip first line (request line) and only process header lines
            for (int i = 1; i < headerLines.length; i++) {
                String line = headerLines[i].trim();
                if (!line.isEmpty() && line.contains(": ")) {
                    String[] parts = line.split(": ", 2);
                    String headerName = parts[0].trim();
                    String headerValue = parts[1].trim();

                    // Skip restricted headers that Java HttpClient handles automatically
                    if (!isRestrictedHeader(headerName)) {
                        requestBuilder.header(headerName, headerValue);
                    }
                }
            }

            // Set appropriate HTTP method
            HttpRequest request;
            if (isGetRequest) {
                request = requestBuilder.GET().build();
            } else if (isPostRequest) {
                // Use the already extracted body from POST request
                request = requestBuilder.POST(HttpRequest.BodyPublishers.ofString(body)).build();
            } else {
                LOGGER.error("Unknown HTTP method for request: {}", requestLine);
                return;
            }

            LOGGER.info("Forwarding HTTP request to: {} {}", targetUri.getHost(), targetUri.getPath());

            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());

            // 输出响应信息
            String responseBodyStr = new String(response.body(), StandardCharsets.UTF_8);
            String logResponseBody = responseBodyStr;
            if (logResponseBody.length() > 500) {
                logResponseBody = responseBodyStr.substring(0, 500) + "... (truncated, total " + response.body().length + " bytes)";
            }

            LOGGER.info("HTTP Response - Status: {}, Content-Type: {}, Content-Length: {} bytes",
                      response.statusCode(),
                      response.headers().firstValue("Content-Type").orElse("unknown"),
                      response.body().length);

            // 对于错误响应，输出更详细信息
            if (response.statusCode() >= 400) {
                LOGGER.error("HTTP Error Response: {} from {}, Body: {}",
                           response.statusCode(), targetUri, logResponseBody);
            } else if (path.startsWith("/query_cur_region") && response.statusCode() != 200) {
                LOGGER.warn("QueryCurRegion non-200 response: {} from {}, Body: {}",
                            response.statusCode(), targetUri, logResponseBody);
            } else {
                LOGGER.debug("HTTP Response Body: {}", logResponseBody);
            }

            // Handle special responses
            LOGGER.debug("Processing response for path: {}", path);
            if (path.startsWith("/query_cur_region")) {
                LOGGER.info("Intercepted /query_cur_region response from: {}", targetUri);

                try {
                    // Extract region name from path for mapping
                    String regionName = extractRegionNameFromPath(path);

                    // Register client-region mapping if KCP proxy is available
                    if (kcpGameProxy != null && regionName != null) {
                        String clientAddress = clientSocket.getInetAddress().toString();
                        kcpGameProxy.registerClientRegion(clientAddress, regionName);
                        LOGGER.info("Registered region '{}' mapping for HTTP client {}", regionName, clientAddress);
                    }

                    // Build the full original request URL for key_id extraction
                    // We need to use the original host and query string, not the cleaned ones
                    String originalHost = UrlExtractor.extractOriginalHost(path + "?" + queryString);
                    String originalRequestUrl;

                    if (originalHost != null) {
                        originalRequestUrl = String.format("https://%s%s%s", originalHost, path,
                            queryString != null && !queryString.isEmpty() ? "?" + queryString : "");
                    } else {
                        // Fallback to targetUri
                        originalRequestUrl = String.format("%s://%s:%d%s%s",
                            targetUri.getScheme(), targetUri.getHost(), targetUri.getPort(),
                            path, queryString != null && !queryString.isEmpty() ? "?" + queryString : "");
                    }

                    // Process the response to modify gate server addresses
                    String modifiedResponse = RegionProtoHandler.processRegionResponse(response.body(), originalRequestUrl);

                    if (modifiedResponse != null) {
                        LOGGER.info("Successfully modified /query_cur_region response to point to MITM proxy");

                        // Write modified response back to client
                        String statusText = getStatusText(response.statusCode());
                        String statusLine = String.format("HTTP/1.1 %d %s\r\n", response.statusCode(), statusText);
                        clientOut.write(statusLine.getBytes(StandardCharsets.UTF_8));

                        // Copy original headers, but update content-type if needed
                        response.headers().map().forEach((name, values) -> {
                            try {
                                for (String value : values) {
                                    if ("content-length".equalsIgnoreCase(name)) {
                                        // Update content-length to match modified response
                                        clientOut.write(String.format("%s: %d\r\n", name, modifiedResponse.getBytes(StandardCharsets.UTF_8).length).getBytes(StandardCharsets.UTF_8));
                                    } else {
                                        clientOut.write(String.format("%s: %s\r\n", name, value).getBytes(StandardCharsets.UTF_8));
                                    }
                                }
                            } catch (IOException e) {
                                LOGGER.error("Error writing HTTP response header: {}", e.getMessage());
                            }
                        });

                        clientOut.write("\r\n".getBytes(StandardCharsets.UTF_8));
                        clientOut.write(modifiedResponse.getBytes(StandardCharsets.UTF_8));
                        clientOut.flush();
                        return; // Early return to skip the normal response writing
                    } else {
                        LOGGER.error("Failed to process /query_cur_region response, sending original");
                    }
                } catch (Exception e) {
                    LOGGER.error("Error processing /query_cur_region response", e);
                }

                // Fallback: log and send original response
                LOGGER.info("Original /query_cur_region response: {}", new String(response.body(), StandardCharsets.UTF_8));
            } else if (path.startsWith("/query_region_list")) {
                LOGGER.info("Intercepted /query_region_list response from: {}", targetUri);

                try {
                    // Process the response to modify dispatch URLs, with original URL for host extraction
                    byte[] modifiedResponse = RegionProtoHandler.processRegionListResponse(response.body(), targetUri.toString());

                    if (modifiedResponse != null) {
                        LOGGER.info("Successfully modified /query_region_list response to point to MITM proxy");

                        // Write modified response back to client
                        String statusText = getStatusText(response.statusCode());
                        String statusLine = String.format("HTTP/1.1 %d %s\r\n", response.statusCode(), statusText);
                        clientOut.write(statusLine.getBytes(StandardCharsets.UTF_8));

                        // Copy original headers, but update content-length and remove content-encoding
                        response.headers().map().forEach((name, values) -> {
                            try {
                                for (String value : values) {
                                    String lowerName = name.toLowerCase();
                                    // Skip content-encoding header since we're not compressing the response
                                    if ("content-encoding".equalsIgnoreCase(name)) {
                                        LOGGER.debug("Removing Content-Encoding header: {}", value);
                                        continue;
                                    }
                                    if ("content-length".equalsIgnoreCase(name)) {
                                        // Update content-length to match modified response
                                        clientOut.write(String.format("%s: %d\r\n", name, modifiedResponse.length).getBytes(StandardCharsets.UTF_8));
                                    } else {
                                        clientOut.write(String.format("%s: %s\r\n", name, value).getBytes(StandardCharsets.UTF_8));
                                    }
                                }
                            } catch (IOException e) {
                                LOGGER.error("Error writing HTTP response header: {}", e.getMessage());
                            }
                        });

                        clientOut.write("\r\n".getBytes(StandardCharsets.UTF_8));
                        clientOut.write(modifiedResponse);
                        clientOut.flush();
                        return; // Early return to skip the normal response writing
                    } else {
                        LOGGER.error("Failed to process /query_region_list response, sending original");
                    }
                } catch (Exception e) {
                    LOGGER.error("Error processing /query_region_list response", e);
                }

                // Fallback: log and send original response
                LOGGER.info("Original /query_region_list response: {}", new String(response.body(), StandardCharsets.UTF_8));
            }

            // Write response back to client
            String statusText = getStatusText(response.statusCode());
            String statusLine = String.format("HTTP/1.1 %d %s\r\n", response.statusCode(), statusText);
            clientOut.write(statusLine.getBytes(StandardCharsets.UTF_8));
            response.headers().map().forEach((name, values) -> {
                try {
                    for (String value : values) {
                        clientOut.write(String.format("%s: %s\r\n", name, value).getBytes(StandardCharsets.UTF_8));
                    }
                } catch (IOException e) {
                    LOGGER.error("Error writing HTTP response header: {}", e.getMessage());
                }
            });
            clientOut.write("\r\n".getBytes(StandardCharsets.UTF_8));
            clientOut.write(response.body());
            clientOut.flush();

        } catch (IOException e) {
            LOGGER.error("Error handling HTTP client: {} - {}", clientSocket.getInetAddress(), e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.error("HTTP client handling interrupted: {}", e.getMessage());
              } finally {
            try {
                clientSocket.close();
            } catch (IOException e) {
                LOGGER.error("Error closing client socket: {}", e.getMessage());
            }
        }
    }

    /**
     * Extract region name from query_cur_region path
     * @param path The request path (e.g., "/query_cur_region/os_asia")
     * @return The region name, or null if not found
     */
    private String extractRegionNameFromPath(String path) {
        if (path == null || !path.startsWith("/query_cur_region")) {
            return null;
        }

        // Remove the "/query_cur_region/" prefix to get region name
        String regionName = path.substring("/query_cur_region/".length()).trim();

        // Handle cases where path might end with query parameters
        int queryIndex = regionName.indexOf('?');
        if (queryIndex > 0) {
            regionName = regionName.substring(0, queryIndex);
        }

        // Remove any trailing slashes
        regionName = regionName.replaceAll("/+$", "");

        return regionName.isEmpty() ? null : regionName;
    }

    /**
     * Set the KCP game proxy for client-region mapping
     * @param kcpGameProxy The KCP game proxy instance
     */
    public void setKcpGameProxy(KcpGameProxy kcpGameProxy) {
        this.kcpGameProxy = kcpGameProxy;
    }

    /**
     * 检查路径是否为需要隔离的监控路径
     * @param path 请求路径
     * @return 是否为隔离路径
     */
    private boolean isIsolatedMonitoringPath(String path) {
        if (path == null) return false;

        // 转换为小写进行匹配，提高匹配准确性
        String normalizedPath = path.toLowerCase();

        for (String isolatedPath : ProxyConfig.ISOLATED_PATHS) {
            if (normalizedPath.startsWith(isolatedPath.toLowerCase())) {
                LOGGER.debug("Path '{}' matches isolated pattern '{}'", path, isolatedPath);
                return true;
            }
        }

        return false;
    }

    /**
     * 为隔离的监控路径创建模拟响应
     * @param path 请求路径
     * @return 模拟的响应内容
     */
    private String createMockMonitoringResponse(String path) {
        if (path == null) return null;

        try {
            // 根据不同的路径返回不同的模拟响应
            if (path.contains("/log")) {
                // 日志上传的模拟响应
                return "{\"code\":0,\"message\":\"OK\",\"data\":{\"log_id\":\"" +
                       java.util.UUID.randomUUID().toString() + "\"}}";
            } else if (path.contains("/crash") || path.contains("/dataUpload")) {
                // 崩溃数据上传的模拟响应
                return "{\"code\":0,\"message\":\"OK\",\"data\":{\"upload_id\":\"" +
                       java.util.UUID.randomUUID().toString() + "\"}}";
            } else if (path.contains("/telemetry") || path.contains("/analytics")) {
                // 遥测/分析数据的模拟响应
                return "{\"code\":0,\"message\":\"OK\",\"data\":{\"processed\":true}}";
            } else if (path.contains("/metrics")) {
                // 指标数据的模拟响应
                return "{\"code\":0,\"message\":\"OK\",\"data\":{\"received\":true}}";
            } else {
                // 默认的通用模拟响应
                return "{\"code\":0,\"message\":\"OK\"}";
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to create mock response for path: {}", path, e);
            // 降级到最基本的响应
            return "{\"code\":0,\"message\":\"OK\"}";
        }
    }
}
