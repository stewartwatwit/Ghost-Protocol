package com.ghostprotocol.backend.auth;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Session-based auth per SYSTEM_ARCHITECTURE.md: deny by default, with only
 * the OAuth entry points and the health check public. The authenticated
 * SecurityContext is placed into the (Spring Session JDBC) HTTP session by
 * AuthController on a successful callback.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http.cors(cors -> {});
        http.authorizeHttpRequests(authorize -> authorize
                // Error dispatches aren't routes; without this a 500 would surface as a 401.
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers("/api/auth/oauth/start", "/callback", "/actuator/health").permitAll()
                .anyRequest().authenticated());
        // A pure REST API behind an SPA: 401 JSON instead of a redirect to a login page.
        http.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint((request, response, exception) -> {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"unauthorized\"}");
        }));
        // Ends only the app session (invalidating it clears the SESSION cookie via
        // Spring Session); the Bungie token/account link is untouched (unlink is M6).
        // Runs before authorization, so it's a 204 with or without a live session.
        http.logout(logout -> logout
                .logoutRequestMatcher(new AntPathRequestMatcher("/api/auth/logout", "POST"))
                .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)));
        // Don't create a session row for every unauthenticated request just to remember it.
        http.requestCache(cache -> cache.requestCache(new NullRequestCache()));
        // Unauthenticated /api/auth/oauth/start would otherwise be rejected by the
        // default CSRF filter; DEPLOYMENT_PLAN.md relies on SameSite=Lax instead.
        http.csrf(AbstractHttpConfigurer::disable);
        return http.build();
    }

    /**
     * Credentialed CORS so the session cookie round-trips from the frontend's
     * origin. Origins are per-environment config (local: the Vite dev server;
     * production: set at M9), never a wildcard. Unset means no cross-origin access.
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource(@Value("${app.cors.allowed-origins:}") List<String> allowedOrigins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST"));
        config.setAllowedHeaders(List.of("Content-Type"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
