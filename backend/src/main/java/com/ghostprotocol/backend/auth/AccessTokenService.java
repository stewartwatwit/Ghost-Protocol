package com.ghostprotocol.backend.auth;

import org.springframework.stereotype.Service;

/** The one way other modules get a user's decrypted Bungie access token, so none of them handle encryption. */
@Service
public class AccessTokenService {

    private final BungieOAuthTokenRepository tokenRepository;
    private final TokenEncryptionService tokenEncryptionService;

    public AccessTokenService(
            BungieOAuthTokenRepository tokenRepository, TokenEncryptionService tokenEncryptionService) {
        this.tokenRepository = tokenRepository;
        this.tokenEncryptionService = tokenEncryptionService;
    }

    /** Throws if the user has no stored token or it can't be decrypted. The message never contains the token. */
    public String accessTokenFor(Long userId) {
        BungieOAuthToken token = tokenRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalStateException("No Bungie token stored for userId=" + userId));
        return tokenEncryptionService.decrypt(token.getAccessTokenEncrypted());
    }
}
