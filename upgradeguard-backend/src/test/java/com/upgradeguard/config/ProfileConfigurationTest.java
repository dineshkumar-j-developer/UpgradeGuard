package com.upgradeguard.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ProfileConfigurationTest {

    @Test
    void baseConfigurationDisablesUntrustedValidationAndExposesHealth() {
        Properties props = loadYaml("application.yml");
        assertEquals("api", props.getProperty("spring.profiles.default"));
        assertEquals("validate", props.getProperty("spring.jpa.hibernate.ddl-auto"));
        assertEquals("health,info", props.getProperty("management.endpoints.web.exposure.include"));
        assertEquals("false", props.getProperty("upgradeguard.validation.enabled"));
    }

    @Test
    void workerProfileDisablesWebServer() {
        Properties worker = loadYaml("application-worker.yml");
        assertEquals("none", worker.getProperty("spring.main.web-application-type"));
        assertNotNull(worker.getProperty("upgradeguard.worker.concurrency"));
    }

    @Test
    void apiAndTestProfilesLoadCleanly() {
        Properties api = loadYaml("application-api.yml");
        Properties test = loadYaml("application-test.yml");
        assertNotNull(api.getProperty("server.port"));
        assertEquals("false", test.getProperty("upgradeguard.validation.enabled"));
    }

    private Properties loadYaml(String path) {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource(path));
        Properties properties = factory.getObject();
        assertNotNull(properties, "Expected YAML properties for " + path);
        return properties;
    }
}
