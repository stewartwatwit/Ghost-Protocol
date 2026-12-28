package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * The only component that speaks HTTP to bungie.net for OAuth. Built on
 * Spring's RestClient per SYSTEM_ARCHITECTURE.md so the X-API-Key header and
 * any future retry/backoff interceptor have a single attachment point.
 */
@Component
public class BungieOAuthClient {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;

    public BungieOAuthClient(
            @Value("${bungie.base-url:https://www.bungie.net}") String baseUrl,
            @Value("${BUNGIE_CLIENT_ID}") String clientId,
            @Value("${BUNGIE_CLIENT_SECRET}") String clientSecret,
            @Value("${BUNGIE_API_KEY}") String apiKey,
            @Value("${bungie.redirect-uri}") String redirectUri,
            @Value("${bungie.oauth.connect-timeout:5s}") Duration connectTimeout,
            @Value("${bungie.oauth.read-timeout:10s}") Duration readTimeout,
            ObjectMapper objectMapper) {
        this.baseUrl = baseUrl;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri;
        this.objectMapper = objectMapper;
        // Keep the JDK factory, not the SimpleClientHttpRequestFactory the other clients use: that one
        // returns an empty body for a 401 reply to a POST, which would hide invalid_grant.
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        requestFactory.setReadTimeout(readTimeout);
        // X-API-Key unconditionally on every outbound call, per SYSTEM_ARCHITECTURE.md.
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader("X-API-Key", apiKey)
                .build();
    }

    public String buildAuthorizeUrl(String state) {
        return baseUrl + "/en/oauth/authorize"
                + "?client_id=" + encode(clientId)
                + "&response_type=code"
                + "&state=" + encode(state)
                + "&redirect_uri=" + encode(redirectUri);
    }

    public TokenResult exchangeAuthorizationCode(String code) {
        String basicAuth = Base64.getEncoder().encodeToString(
                (clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        String formBody = "grant_type=authorization_code"
                + "&code=" + encode(code)
                + "&redirect_uri=" + encode(redirectUri);

        TokenExchangeResponse response = restClient.post()
                .uri(baseUrl + "/platform/app/oauth/token/")
                .header("Authorization", "Basic " + basicAuth)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(formBody)
                .retrieve()
                .body(TokenExchangeResponse.class);

        return new TokenResult(
                response.accessToken(), response.refreshToken(), response.expiresIn(), response.refreshExpiresIn());
    }

    public TokenResult refreshAccessToken(String refreshToken) {
        String basicAuth = Base64.getEncoder().encodeToString(
                (clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        String formBody = "grant_type=refresh_token"
                + "&refresh_token=" + encode(refreshToken);

        TokenExchangeResponse response;
        try {
            response = restClient.post()
                    .uri(baseUrl + "/platform/app/oauth/token/")
                    .header("Authorization", "Basic " + basicAuth)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(formBody)
                    .retrieve()
                    .body(TokenExchangeResponse.class);
        } catch (HttpClientErrorException e) {
            if (isInvalidGrant(e)) {
                throw new BungieInvalidGrantException(e);
            }
            throw e;
        }

        return new TokenResult(
                response.accessToken(), response.refreshToken(), response.expiresIn(), response.refreshExpiresIn());
    }

    private boolean isInvalidGrant(HttpClientErrorException e) {
        try {
            JsonNode body = objectMapper.readTree(e.getResponseBodyAsByteArray());
            return "invalid_grant".equals(body.path("error").asText(null));
        } catch (IOException parseFailure) {
            return false;
        }
    }

    public MembershipResult getMembershipsForCurrentUser(String accessToken) {
        MembershipsEnvelope envelope = restClient.get()
                .uri(baseUrl + "/Platform/User/GetMembershipsForCurrentUser/")
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(MembershipsEnvelope.class);

        MembershipsEnvelope.BungieNetUserDto bungieNetUser =
                envelope.response() == null ? null : envelope.response().bungieNetUser();
        if (bungieNetUser == null) {
            throw new RestClientException("Bungie membership response is missing bungieNetUser");
        }
        return new MembershipResult(bungieNetUser.membershipId(), bungieNetUser.displayName());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
