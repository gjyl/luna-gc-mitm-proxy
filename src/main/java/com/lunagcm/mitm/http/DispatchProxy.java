package com.lunagcm.mitm.http;

import com.lunagcm.mitm.config.ProxyConfig;
import com.lunagcm.mitm.crypto.CryptoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DispatchProxy implements Runnable {
    private static final Logger LOGGER = LoggerFactory.getLogger(DispatchProxy.class);
    private ServerSocket serverSocket;
    private final HttpClient httpClient = HttpClient.newHttpClient();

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

            // Read HTTP request properly - read until end of headers (\r\n\r\n)
            StringBuilder httpRequestBuilder = new StringBuilder();
            byte[] buffer = new byte[1024];
            boolean headersComplete = false;

            while (!headersComplete) {
                int bytesRead = clientIn.read(buffer);
                if (bytesRead == -1) break;

                httpRequestBuilder.append(new String(buffer, 0, bytesRead, StandardCharsets.UTF_8));

                // Check for end of headers
                if (httpRequestBuilder.toString().contains("\r\n\r\n")) {
                    headersComplete = true;
                }
            }

            String fullRequest = httpRequestBuilder.toString();
            if (fullRequest.isEmpty()) {
                LOGGER.warn("Empty HTTP request received");
                return;
            }

            String requestLine = fullRequest.split("\n")[0].trim();
            LOGGER.debug("Full request: {}", fullRequest);
            LOGGER.debug("Request line: [{}]", requestLine);

            // Simple HTTP request parsing - handle both GET and POST
            Pattern getPattern = Pattern.compile("GET\\s+(.+)\\s+HTTP/1\\.1", Pattern.CASE_INSENSITIVE);
            Pattern postPattern = Pattern.compile("POST\\s+(.+)\\s+HTTP/1\\.1", Pattern.CASE_INSENSITIVE);

            Matcher getMatcher = getPattern.matcher(requestLine);
            Matcher postMatcher = postPattern.matcher(requestLine);

            LOGGER.debug("GET pattern matches: {}", getMatcher.matches());
            LOGGER.debug("POST pattern matches: {}", postMatcher.matches());

            String path;
            boolean isGetRequest = false;
            boolean isPostRequest = false;

            if (getMatcher.matches()) {
                path = getMatcher.group(1);
                isGetRequest = true;
                LOGGER.debug("Parsed GET path: {}", path);
            } else if (postMatcher.matches()) {
                path = postMatcher.group(1);
                isPostRequest = true;
                LOGGER.debug("Parsed POST path: {}", path);
            } else {
                LOGGER.warn("Unhandled HTTP request: [{}]", requestLine);
                return;
            }

            URI targetUri = URI.create(String.format("http://%s:%d%s", ProxyConfig.TARGET_DISPATCH_HOST, ProxyConfig.TARGET_DISPATCH_PORT, path));

            HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(targetUri);
            // Reconstruct request headers (skip restricted headers)
            for (String line : fullRequest.split("\n")) {
                if (line.contains(": ")) {
                    String[] parts = line.split(": ", 2);
                    String headerName = parts[0].trim();
                    String headerValue = parts[1].trim();

                    // Skip restricted headers that Java HttpClient handles automatically
                    if (!headerName.equalsIgnoreCase("Host") &&
                        !headerName.equalsIgnoreCase("Connection") &&
                        !headerName.equalsIgnoreCase("Content-Length")) {
                        requestBuilder.header(headerName, headerValue);
                    }
                }
            }

            // Set appropriate HTTP method
            HttpRequest request;
            if (isGetRequest) {
                request = requestBuilder.GET().build();
            } else if (isPostRequest) {
                // Extract body from POST request
                String[] requestParts = fullRequest.split("\r\n\r\n", 2);
                String body = requestParts.length > 1 ? requestParts[1] : "";
                request = requestBuilder.POST(HttpRequest.BodyPublishers.ofString(body)).build();
            } else {
                LOGGER.error("Unknown HTTP method for request: {}", requestLine);
                return;
            }

            LOGGER.debug("Forwarding HTTP request: {} -> {}", clientSocket.getInetAddress(), targetUri);

            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());

            // Log special responses if needed
            if (path.startsWith("/query_cur_region")) {
                LOGGER.info("Intercepted /query_cur_region response ({}): {}", targetUri, new String(response.body(), StandardCharsets.UTF_8));
                // Here you might parse QueryCurRegionRspJson if it were needed for KCP setup,
                // but for KCP, the key exchange is done separately.
            }

            // Write response back to client
            String statusLine = String.format("HTTP/1.1 %d %s\r\n", response.statusCode(), response.statusCode());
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
}