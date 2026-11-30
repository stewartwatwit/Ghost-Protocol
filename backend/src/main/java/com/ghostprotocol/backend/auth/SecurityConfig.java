package com.ghostprotocol.backend.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Minimal/permissive scaffolding config. Real authentication and
 * authorization land in M2 (see SYSTEM_ARCHITECTURE.md's Authentication Flow
 * and Security Boundaries sections).
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
        // Unauthenticated /api/auth/oauth/start would otherwise be rejected by the
        // default CSRF filter; DEPLOYMENT_PLAN.md relies on SameSite=Lax instead.
        http.csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }
}
