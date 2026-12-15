package com.persiangulfwiki.core.config;

import com.persiangulfwiki.core.TestcontainersConfiguration;

import io.lettuce.core.SslVerifyMode;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RedisTlsConfigIntegrationTests {

    private static final String PROBE_KEY = "redis-tls-config-test:probe";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private LettuceConnectionFactory connectionFactory;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void defaultRedisConnectionStaysPlainVerifiedAndReachable() {
        LettuceClientConfiguration clientConfiguration = connectionFactory.getClientConfiguration();

        assertThat(context.getBeansOfType(RedisTlsConfig.class)).isEmpty();
        assertThat(clientConfiguration.isUseSsl()).isFalse();
        assertThat(clientConfiguration.getVerifyMode()).isEqualTo(SslVerifyMode.FULL);

        redisTemplate.opsForValue().set(PROBE_KEY, "ok");
        assertThat(redisTemplate.opsForValue().get(PROBE_KEY)).isEqualTo("ok");
        redisTemplate.delete(PROBE_KEY);
    }

    @Nested
    @TestPropertySource(properties = "app.redis.verify-peer=false")
    class HerokuSettings {

        @Autowired
        private LettuceConnectionFactory herokuConnectionFactory;

        @Test
        void verifyPeerFalseUsesTlsWithoutPeerVerification() {
            LettuceClientConfiguration clientConfiguration = herokuConnectionFactory.getClientConfiguration();

            assertThat(clientConfiguration.isUseSsl()).isTrue();
            assertThat(clientConfiguration.getVerifyMode()).isEqualTo(SslVerifyMode.NONE);
        }
    }
}
