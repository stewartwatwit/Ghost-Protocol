package com.ghostprotocol.backend.auth;

import com.ghostprotocol.backend.bungie.BungieOAuthClient;
import com.ghostprotocol.backend.bungie.MembershipResult;
import com.ghostprotocol.backend.bungie.TokenResult;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Orchestrates the post-callback half of the OAuth flow: token exchange,
 * identity resolution, and find-or-create account linking. Transactional so
 * a failure partway never leaves a User row without its token row or vice
 * versa.
 */
@Service
public class OAuthLoginService {

    private final BungieOAuthClient bungieOAuthClient;
    private final UserRepository userRepository;
    private final BungieOAuthTokenRepository tokenRepository;
    private final TokenEncryptionService tokenEncryptionService;
    private final ApplicationEventPublisher eventPublisher;

    public OAuthLoginService(
            BungieOAuthClient bungieOAuthClient,
            UserRepository userRepository,
            BungieOAuthTokenRepository tokenRepository,
            TokenEncryptionService tokenEncryptionService,
            ApplicationEventPublisher eventPublisher) {
        this.bungieOAuthClient = bungieOAuthClient;
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.tokenEncryptionService = tokenEncryptionService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public User completeLogin(String authorizationCode) {
        TokenResult tokens = bungieOAuthClient.exchangeAuthorizationCode(authorizationCode);
        MembershipResult membership = bungieOAuthClient.getMembershipsForCurrentUser(tokens.accessToken());

        User user = userRepository.findByBungieMembershipId(membership.bungieMembershipId())
                .orElseGet(User::new);
        user.setBungieMembershipId(membership.bungieMembershipId());
        user.setDisplayName(membership.displayName());
        user.setStatus(UserStatus.active);
        user.setLastLoginAt(Instant.now());
        user = userRepository.save(user);
        // Flush now so the UPDATE takes the user row's lock: a second login for the same
        // user then waits here for the first to commit, and so sees its pending sync row.
        userRepository.flush();

        BungieOAuthToken tokenRow = tokenRepository.findByUserId(user.getId())
                .orElseGet(BungieOAuthToken::new);
        tokenRow.setUserId(user.getId());
        tokenRow.setAccessTokenEncrypted(tokenEncryptionService.encrypt(tokens.accessToken()));
        tokenRow.setRefreshTokenEncrypted(tokenEncryptionService.encrypt(tokens.refreshToken()));
        tokenRow.setAccessTokenExpiresAt(Instant.now().plusSeconds(tokens.expiresInSeconds()));
        tokenRow.setRefreshTokenExpiresAt(
                tokens.refreshExpiresInSeconds() == null
                        ? null
                        : Instant.now().plusSeconds(tokens.refreshExpiresInSeconds()));
        tokenRow.setNeedsReauth(false);
        tokenRepository.save(tokenRow);

        eventPublisher.publishEvent(new UserLoggedInEvent(user.getId()));
        return user;
    }
}
