package com.ghostprotocol.backend.auth;

import com.ghostprotocol.backend.bungie.BungieOAuthClient;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.HtmlUtils;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

/**
 * Real endpoints must match what's already registered with Bungie exactly
 * (GET /callback, not /api/auth/oauth/callback — see SYSTEM_ARCHITECTURE.md).
 * Session-based auth on other API routes is future work (roadmap M2 bullet 4);
 * this plain HttpSession use for the state nonce is a temporary stand-in.
 */
@RestController
public class AuthController {

    private static final String SESSION_STATE_ATTRIBUTE = "oauthState";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final BungieOAuthClient bungieOAuthClient;
    private final OAuthLoginService oAuthLoginService;

    public AuthController(BungieOAuthClient bungieOAuthClient, OAuthLoginService oAuthLoginService) {
        this.bungieOAuthClient = bungieOAuthClient;
        this.oAuthLoginService = oAuthLoginService;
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
            HttpSession session) {
        if (error != null) {
            return badRequestText("Bungie authorization failed: " + HtmlUtils.htmlEscape(error));
        }

        Object expectedState = session.getAttribute(SESSION_STATE_ATTRIBUTE);
        session.removeAttribute(SESSION_STATE_ATTRIBUTE);
        if (code == null || expectedState == null || !expectedState.equals(state)) {
            return badRequestText("Invalid or missing OAuth state/code.");
        }

        User user = oAuthLoginService.completeLogin(code);
        String html = "<html><body><h1>Login successful</h1><p>Linked internal user: "
                + HtmlUtils.htmlEscape(String.valueOf(user.getDisplayName()))
                + " (id=" + user.getId() + ")</p></body></html>";
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }

    @ExceptionHandler(RestClientException.class)
    public ResponseEntity<String> handleBungieFailure(RestClientException exception) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body("Bungie request failed.");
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
