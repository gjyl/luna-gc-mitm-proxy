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

            byte[] requestBytes = clientIn.readNBytes(8192); // Read initial request line and headers
            String requestLine = new String(requestBytes, StandardCharsets.UTF_8).split("\n")[0];
            
            // Simple HTTP request parsing
            Pattern getPattern = Pattern.compile("GET (.+) HTTP/1\\.1");
            Matcher matcher = getPattern.matcher(requestLine);

            if (!matcher.matches()) {
                LOGGER.warn("Unhandled HTTP request: {}", requestLine);
                return;
            }

            String path = matcher.group(1);
            URI targetUri = URI.create(String.format("http://%s:%d%s", ProxyConfig.TARGET_DISPATCH_HOST, ProxyConfig.TARGET_DISPATCH_PORT, path));

            HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(targetUri);
            
            // Reconstruct request headers (simple version)
            String fullRequest = new String(requestBytes, StandardCharsets.UTF_8);
            for (String line : fullRequest.split("\n")) {
                if (line.contains(": ")) {
                    String[] parts = line.split(": ", 2);
                    requestBuilder.header(parts[0], parts[1].trim());
                }
            }
            HttpRequest request = requestBuilder.GET().build();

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