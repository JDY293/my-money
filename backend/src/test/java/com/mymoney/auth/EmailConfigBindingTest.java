package com.mymoney.auth;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * application.yml / application-local.yml / application-tailscale.yml 프로파일 우선순위와
 * EMAIL_PROVIDER_CONFIGURED 환경변수 바인딩 검증 (DB/네트워크 미사용).
 */
class EmailConfigBindingTest {

    private final YamlPropertySourceLoader loader = new YamlPropertySourceLoader();

    private ConfigurableEnvironment buildLocalTailscaleEnv(Map<String, Object> envVars) throws IOException {
        ConfigurableEnvironment env = new StandardEnvironment();
        env.setActiveProfiles("local", "tailscale");

        // OS env var layer (higher precedence than application*.yml in Spring Boot)
        env.getPropertySources().addFirst(new MapPropertySource("testEnv", envVars));

        // Load YAML property sources in Spring Boot precedence order (tailscale > local > default)
        addYaml(env, "application-tailscale.yml", "tailscaleConfig");
        addYaml(env, "application-local.yml", "localConfig");
        addYaml(env, "application.yml", "defaultConfig");
        return env;
    }

    private void addYaml(ConfigurableEnvironment env, String path, String name) throws IOException {
        List<PropertySource<?>> sources = loader.load(name, new ClassPathResource(path));
        for (PropertySource<?> ps : sources) {
            env.getPropertySources().addLast(ps);
        }
    }

    @Test
    void defaultsToFalseWhenEnvVarIsUnset() throws IOException {
        ConfigurableEnvironment env = buildLocalTailscaleEnv(Map.of("ORACLE_DB_PASSWORD", "dummy", "TAILSCALE_BIND_IP", "127.0.0.1"));
        assertFalse(Boolean.parseBoolean(env.getProperty("app.email.provider-configured")));
    }

    @Test
    void resolvesFalseWhenEnvVarIsFalse() throws IOException {
        ConfigurableEnvironment env = buildLocalTailscaleEnv(Map.of(
            "ORACLE_DB_PASSWORD", "dummy",
            "TAILSCALE_BIND_IP", "127.0.0.1",
            "EMAIL_PROVIDER_CONFIGURED", "false"
        ));
        assertFalse(Boolean.parseBoolean(env.getProperty("app.email.provider-configured")));
    }

    @Test
    void resolvesTrueWhenEnvVarIsTrueUnderLocalTailscale() throws IOException {
        ConfigurableEnvironment env = buildLocalTailscaleEnv(Map.of(
            "ORACLE_DB_PASSWORD", "dummy",
            "TAILSCALE_BIND_IP", "127.0.0.1",
            "EMAIL_PROVIDER_CONFIGURED", "true",
            "MAIL_HOST", "smtp.gmail.com",
            "MAIL_PORT", "587",
            "APP_PUBLIC_URL", "https://jdy293.github.io/my-money"
        ));
        assertTrue(Boolean.parseBoolean(env.getProperty("app.email.provider-configured")));
        assertEquals("smtp.gmail.com", env.getProperty("spring.mail.host"));
        assertEquals("587", env.getProperty("spring.mail.port"));
        assertEquals("https://jdy293.github.io/my-money", env.getProperty("app.public-url"));
    }
}
