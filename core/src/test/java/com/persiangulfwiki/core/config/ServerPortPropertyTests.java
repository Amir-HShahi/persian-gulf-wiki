package com.persiangulfwiki.core.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

// Reads the main application.yaml from disk: src/test/resources has its own application.yaml, which
// replaces the main one on the test classpath, so no Spring test context ever sees server.port.
class ServerPortPropertyTests {

    private static final FileSystemResource MAIN_APPLICATION_YAML =
            new FileSystemResource("src/main/resources/application.yaml");

    @Test
    void serverPortDefaultsTo8080WithoutPortVariable() throws IOException {
        assertThat(resolveServerPort(new MockEnvironment())).isEqualTo("8080");
    }

    @Test
    void portVariableSetsServerPort() throws IOException {
        assertThat(resolveServerPort(new MockEnvironment().withProperty("PORT", "5123"))).isEqualTo("5123");
    }

    private static String resolveServerPort(MockEnvironment environment) throws IOException {
        new YamlPropertySourceLoader()
                .load("application.yaml", MAIN_APPLICATION_YAML)
                .forEach(environment.getPropertySources()::addLast);
        return environment.getProperty("server.port");
    }
}
