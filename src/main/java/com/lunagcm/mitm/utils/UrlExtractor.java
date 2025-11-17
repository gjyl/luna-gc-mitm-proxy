package com.lunagcm.mitm.utils;

import com.lunagcm.mitm.config.ProxyConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * URL处理工具类
 * 用于解析和构建HTTP请求/响应中的URL，支持原始主机转发功能
 */
public class UrlExtractor {
    private static final Logger LOGGER = LoggerFactory.getLogger(UrlExtractor.class);

    /**
     * 从URL中提取original_host参数
     * @param url 完整的URL字符串
     * @return original_host参数值，如果不存在则返回null
     */
    public static String extractOriginalHost(String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }

        try {
            URI uri = new URI(url);
            String query = uri.getQuery();
            if (query == null) {
                return null;
            }

            // 解析查询参数
            Map<String, String> params = parseQueryParams(query);
            String originalHost = params.get(ProxyConfig.ORIGINAL_HOST_PARAM_NAME);

            if (originalHost != null && !originalHost.trim().isEmpty()) {
                LOGGER.debug("Extracted original_host: '{}' from URL: {}", originalHost, url);
                return originalHost.trim();
            }
        } catch (URISyntaxException e) {
            LOGGER.warn("Failed to parse URL for original_host extraction: {}", url, e);
        }

        return null;
    }

    /**
     * 构建目标URI，支持原始主机转发
     * @param originalPath 原始请求路径
     * @param queryString 查询字符串（可选）
     * @return 构建的目标URI
     */
    public static URI buildTargetUri(String originalPath, String queryString) {
        if (!ProxyConfig.ENABLE_ORIGINAL_HOST_FORWARDING) {
            // 如果未启用原始主机转发，使用默认配置
            return buildDefaultUri(originalPath, queryString);
        }

        // 尝试从查询参数中提取original_host
        String fullUrl = originalPath;
        if (queryString != null && !queryString.isEmpty()) {
            fullUrl = originalPath + "?" + queryString;
        }

        String originalHost = extractOriginalHost(fullUrl);

        if (originalHost != null) {
            // 使用原始主机构建URI
            try {
                String protocol = "https"; // 官方服务器通常使用HTTPS

                // 处理查询字符串中的特殊情况：original_host参数可能包含多余的 ? 符号
                String cleanedQuery = cleanQueryString(queryString);
                String newQuery = removeOriginalHostParam(cleanedQuery);

                String targetUrl;
                if (newQuery != null && !newQuery.isEmpty()) {
                    targetUrl = String.format("%s://%s%s?%s", protocol, originalHost, originalPath, newQuery);
                } else {
                    targetUrl = String.format("%s://%s%s", protocol, originalHost, originalPath);
                }

                URI targetUri = new URI(targetUrl);
                LOGGER.info("Forwarding to original host: {} -> {}", fullUrl, targetUri);
                return targetUri;

            } catch (URISyntaxException e) {
                LOGGER.error("Failed to build URI for original host: {}", originalHost, e);
                // 降级到默认配置
                return buildDefaultUri(originalPath, queryString);
            }
        } else {
            // 没有original_host，使用默认配置
            return buildDefaultUri(originalPath, queryString);
        }
    }

    /**
     * 构建默认目标URI（转发到配置的默认服务器）
     * @param path 请求路径
     * @param queryString 查询字符串
     * @return 构建的默认URI
     */
    private static URI buildDefaultUri(String path, String queryString) {
        try {
            // 如果启用了原始主机转发但没有找到 original_host，则抛出错误
            if (ProxyConfig.ENABLE_ORIGINAL_HOST_FORWARDING) {
                throw new RuntimeException("Original host forwarding is enabled but no original_host parameter found. " +
                    "This request cannot be processed safely.");
            }

            // 使用默认配置（仅用于非原始主机转发模式）
            String protocol = ProxyConfig.TARGET_DISPATCH_HTTPS ? "https" : "http";
            String fullUrl;

            if (queryString != null && !queryString.isEmpty()) {
                fullUrl = String.format("%s://%s:%d%s?%s",
                    protocol, ProxyConfig.TARGET_DISPATCH_HOST,
                    ProxyConfig.TARGET_DISPATCH_PORT, path, queryString);
            } else {
                fullUrl = String.format("%s://%s:%d%s",
                    protocol, ProxyConfig.TARGET_DISPATCH_HOST,
                    ProxyConfig.TARGET_DISPATCH_PORT, path);
            }

            return new URI(fullUrl);
        } catch (URISyntaxException e) {
            LOGGER.error("Failed to build default URI for path: {}", path, e);
            throw new RuntimeException("Failed to build URI", e);
        }
    }

    /**
     * 在URL中添加original_host参数
     * @param originalUrl 原始URL
     * @param originalHost 要添加的original_host值
     * @return 包含original_host参数的新URL
     */
    public static String addOriginalHostToUrl(String originalUrl, String originalHost) {
        if (originalUrl == null || originalHost == null || originalHost.trim().isEmpty()) {
            return originalUrl;
        }

        try {
            URI uri = new URI(originalUrl);
            String query = uri.getQuery();

            // 解析现有查询参数
            Map<String, String> params = new LinkedHashMap<>();
            if (query != null) {
                params.putAll(parseQueryParams(query));
            }

            // 添加或更新original_host参数
            params.put(ProxyConfig.ORIGINAL_HOST_PARAM_NAME, originalHost.trim());

            // 构建新的查询字符串
            String newQuery = buildQueryString(params);

            // 构建新的URL
            URI newUri = new URI(
                uri.getScheme(),
                uri.getUserInfo(),
                uri.getHost(),
                uri.getPort(),
                uri.getPath(),
                newQuery.isEmpty() ? null : newQuery,
                uri.getFragment()
            );

            LOGGER.debug("Added original_host to URL: {} -> {}", originalUrl, newUri.toString());
            return newUri.toString();

        } catch (URISyntaxException e) {
            LOGGER.warn("Failed to add original_host to URL: {}", originalUrl, e);
            return originalUrl;
        }
    }

    /**
     * 解析查询参数
     * @param query 查询字符串
     * @return 参数映射
     */
    private static Map<String, String> parseQueryParams(String query) {
        Map<String, String> params = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return params;
        }

        String[] pairs = query.split("&");
        for (String pair : pairs) {
            String[] keyValue = pair.split("=", 2);
            if (keyValue.length == 2) {
                try {
                    params.put(keyValue[0], java.net.URLDecoder.decode(keyValue[1], "UTF-8"));
                } catch (Exception e) {
                    params.put(keyValue[0], keyValue[1]);
                }
            } else if (keyValue.length == 1) {
                params.put(keyValue[0], "");
            }
        }

        return params;
    }

    /**
     * 构建查询字符串
     * @param params 参数映射
     * @return 查询字符串
     */
    private static String buildQueryString(Map<String, String> params) {
        if (params.isEmpty()) {
            return "";
        }

        StringBuilder queryBuilder = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (queryBuilder.length() > 0) {
                queryBuilder.append("&");
            }

            try {
                String encodedValue = java.net.URLEncoder.encode(entry.getValue(), "UTF-8");
                queryBuilder.append(entry.getKey()).append("=").append(encodedValue);
            } catch (Exception e) {
                queryBuilder.append(entry.getKey()).append("=").append(entry.getValue());
            }
        }

        return queryBuilder.toString();
    }

    /**
     * 从完整URL中提取路径部分
     * @param url 完整URL
     * @return 路径部分
     */
    private static String extractPathOnly(String url) {
        try {
            URI uri = new URI(url);
            String path = uri.getPath();
            return path != null ? path : "/";
        } catch (URISyntaxException e) {
            LOGGER.warn("Failed to extract path from URL: {}", url, e);
            return "/";
        }
    }

    /**
     * 清理查询字符串，处理格式错误
     * @param query 原始查询字符串
     * @return 清理后的查询字符串
     */
    private static String cleanQueryString(String query) {
        if (query == null || query.isEmpty()) {
            return query;
        }

        // 检查 original_host 参数是否包含非法的 ? 符号
        int originalHostIndex = query.indexOf(ProxyConfig.ORIGINAL_HOST_PARAM_NAME + "=");
        if (originalHostIndex >= 0) {
            int hostValueStart = originalHostIndex + ProxyConfig.ORIGINAL_HOST_PARAM_NAME.length() + 1;
            int nextParamIndex = query.indexOf('&', hostValueStart);
            int questionMarkIndex = query.indexOf('?', hostValueStart);

            if (questionMarkIndex >= 0 && (nextParamIndex == -1 || questionMarkIndex < nextParamIndex)) {
                // 找到了非法的 ? 符号，需要修正
                String beforeQuestion = query.substring(0, questionMarkIndex);
                String afterQuestion = questionMarkIndex + 1 < query.length() ?
                    query.substring(questionMarkIndex + 1) : "";

                // 将 ? 替换为 & 来连接剩余的参数
                if (!afterQuestion.isEmpty()) {
                    query = beforeQuestion + "&" + afterQuestion;
                } else {
                    query = beforeQuestion;
                }

                LOGGER.debug("Cleaned query string, removed illegal ? separator: {}", query);
            }
        }

        return query;
    }

    /**
     * 从查询字符串中移除original_host参数
     * @param query 查询字符串
     * @return 移除original_host参数后的查询字符串
     */
    private static String removeOriginalHostParam(String query) {
        if (query == null || query.isEmpty()) {
            return query;
        }

        Map<String, String> params = parseQueryParams(query);
        params.remove(ProxyConfig.ORIGINAL_HOST_PARAM_NAME);
        return buildQueryString(params);
    }

    /**
     * 检查URL是否包含original_host参数
     * @param url URL字符串
     * @return 是否包含original_host参数
     */
    public static boolean hasOriginalHost(String url) {
        return extractOriginalHost(url) != null;
    }
}