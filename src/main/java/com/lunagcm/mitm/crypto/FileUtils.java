package com.lunagcm.mitm.crypto;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Objects;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

public final class FileUtils {
    private static final Logger LOGGER = LoggerFactory.getLogger(FileUtils.class);

    public static byte[] readResource(String path) {
        try (InputStream is = FileUtils.class.getResourceAsStream(path)) {
            if (is == null) {
                LOGGER.error("Resource not found: {}", path);
                return new byte[0];
            }
            return is.readAllBytes();
        } catch (IOException e) {
            LOGGER.error("Error reading resource: {}", path, e);
            return new byte[0];
        }
    }

    public static byte[] read(Path path) throws IOException {
        return Files.readAllBytes(path);
    }

    public static Stream<Path> getPathsFromResource(String resourcePath) throws URISyntaxException, IOException {
        // This is a simplified version, the original Grasscutter FileUtils handles JARs and directories more robustly.
        // For a simple proxy, assuming resources are directly on the classpath (e.g., in target/classes or src/main/resources).
        // If running from JAR, this part needs more robust handling like the original FileUtils.
        return Files.list(Path.of(Objects.requireNonNull(FileUtils.class.getResource(resourcePath)).toURI()));
    }
}