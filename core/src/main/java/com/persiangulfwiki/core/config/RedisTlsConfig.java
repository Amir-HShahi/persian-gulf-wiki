package com.persiangulfwiki.core.config;

import io.lettuce.core.SslVerifyMode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// Heroku Key-Value Store accepts TLS only, behind a self-signed certificate made per instance with
// no CA to trust, so Heroku's documented client setup is to encrypt without verifying the peer.
// Only application-heroku.yaml turns verification off; every other environment keeps it, and
// without this property nothing here is registered. Turning it off also turns TLS on.
@Configuration
@ConditionalOnProperty(name = "app.redis.verify-peer", havingValue = "false")
public class RedisTlsConfig {

    @Bean
    LettuceClientConfigurationBuilderCustomizer redisTlsWithoutPeerVerification() {
        return builder -> builder.useSsl().verifyPeer(SslVerifyMode.NONE);
    }
}
