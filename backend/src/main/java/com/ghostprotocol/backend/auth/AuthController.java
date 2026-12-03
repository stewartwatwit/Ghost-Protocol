package com.ghostprotocol.backend.auth;

import com.ghostprotocol.backend.bungie.BungieOAuthClient;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.HtmlUtils;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Real endpoints must match what's already registered with Bungie exactly
 * (GET /callback, not /api/auth/oauth/callback — see SYSTEM_ARCHITECTURE.md).
 * The pre-login session holds the OAuth state nonce; a successful callback
 * regenerates the session ID and stores the authenticated User in it.
 */
@RestController
public class AuthController {

    private static final String SESSION_STATE_ATTRIBUTE = "oauthState";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final BungieOAuthClient bungieOAuthClient;
    private final OAuthLoginService oAuthLoginService;
    private final BungieOAuthTokenRepository tokenRepository;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

    public AuthController(
            BungieOAuthClient bungieOAuthClient,
            OAuthLoginService oAuthLoginService,
            BungieOAuthTokenRepository tokenRepository) {
        this.bungieOAuthClient = bungieOAuthClient;
        this.oAuthLoginService = oAuthLoginService;
        this.tokenRepository = tokenRepository;
    }

    @PostMapping("/api/auth/oauth/start")
    public ResponseEntity<Map<String, String>> start(HttpSession session) {
        String state = generateState();
        session.setAttribute(SESSION_STATE_ATTRIBUTE, state);
        return ResponseEntity.ok(Map.of("authorizeUrl", bungieOAuthClient.buildAuthorizeUrl(state)));
    }

    @GetMapping("/callback")
    public ResponseEntity<String> callback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            HttpSession session,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (error != null) {
            return badRequestText("Bungie authorization failed: " + HtmlUtils.htmlEscape(error));
        }

        Object expectedState = session.getAttribute(SESSION_STATE_ATTRIBUTE);
        session.removeAttribute(SESSION_STATE_ATTRIBUTE);
        if (code == null || expectedState == null || !expectedState.equals(state)) {
            return badRequestText("Invalid or missing OAuth state/code.");
        }

        User user = oAuthLoginService.completeLogin(code);
        establishSession(user, request, response);
        String html = "<html><body><h1>Login successful</h1><p>Linked internal user: "
                + HtmlUtils.htmlEscape(String.valueOf(user.getDisplayName()))
                + " (id=" + user.getId() + ")</p></body></html>";
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }

    @GetMapping("/api/auth/me")
    public MeResponse me(@AuthenticationPrincipal User user) {
        boolean needsReauth = tokenRepository.findByUserId(user.getId())
                .map(BungieOAuthToken::isNeedsReauth)
                .orElse(true);
        return new MeResponse(user.getId(), user.getDisplayName(), needsReauth);
    }

    public record MeResponse(Long id, String displayName, boolean needsReauth) {
    }

    @ExceptionHandler(RestClientException.class)
    public ResponseEntity<String> handleBungieFailure(RestClientException exception) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body("Bungie request failed.");
    }

    /**
     * Session fixation protection: the pre-login session ID (which held the
     * state nonce) is replaced before the authenticated context is stored.
     * Spring Security's own changeSessionId strategy only runs inside its
     * authentication filters, not for a controller-driven login like this.
     */
    private void establishSession(User user, HttpServletRequest request, HttpServletResponse response) {
        request.changeSessionId();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }

    private static ResponseEntity<String> badRequestText(String message) {
        return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN).body(message);
    }

    private static String generateState() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
