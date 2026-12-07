package com.aub.smd.sml.config;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.rest.api.RestConnector;
import com.aub.smd.rest.api.RestConnectorFactory;
import com.aub.smd.sml.api.SmlClient;
import com.aub.smd.sml.config.SmlProperties;
import com.aub.smd.sml.infra.SmlResponseMapper;
import com.aub.smd.sml.infra.SmlTokenAuth;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SmlProperties.class)
class SmlClientConfig {

    private static final Logger log = LoggerFactory.getLogger(SmlClientConfig.class);

    /** Connect 5 s, read 60 s (CLAUDE.md §6). */
    @Bean
    RestConnector smlConnector(RestConnectorFactory factory, SmlProperties properties) {
        return factory.create(properties.connectorSettings());
    }

    /** Spring calls close() at shutdown → SML logout. */
    @Bean
    SmlTokenAuth smlTokenAuth(RestConnector smlConnector, SmlProperties properties, Clock clock) {
        if (!properties.auth().configured()) {
            log.warn("SML_USERNAME / SML_PASSWORD not set: OCR calls will fail until they are (see ~/.safemate/smd.config)");
        }
        return new SmlTokenAuth(smlConnector, properties.auth(), clock);
    }

    @Bean
    SmlClient smlClient(RestConnector smlConnector, SmlTokenAuth smlTokenAuth, SmlProperties properties,
                        JsonMapper json) {
        return new SmlClient(smlConnector, smlTokenAuth, new SmlResponseMapper(json, properties));
    }
}
