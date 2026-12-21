package com.ghostprotocol.backend.bungie;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The only component that speaks HTTP to Bungie for activity history and
 * post-game reports. It only fetches and translates: no retries, no storage.
 */
@Component
public class BungieActivityClient {

    private static final Logger log = LoggerFactory.getLogger(BungieActivityClient.class);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    private static final int PAGE_SIZE = 250;
    private static final int SUCCESS = 1;

    private final RestClient restClient;
    private final String baseUrl;
    private final String statsBaseUrl;

    public BungieActivityClient(
            @Value("${bungie.base-url:https://www.bungie.net}") String baseUrl,
            @Value("${bungie.stats-base-url:https://stats.bungie.net}") String statsBaseUrl,
            @Value("${BUNGIE_API_KEY}") String apiKey) {
        this.baseUrl = baseUrl;
        this.statsBaseUrl = statsBaseUrl;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader("X-API-Key", apiKey)
                .build();
    }

    /** One page (from 0) of a character's history across all modes, requested as the user. */
    public ActivityHistoryPage fetchActivityHistory(int membershipType, String membershipId, String characterId,
            int page, String accessToken) {
        ActivityHistoryDto response = fetch(
                restClient.get()
                        .uri(baseUrl + "/Platform/Destiny2/" + membershipType + "/Account/" + membershipId
                                + "/Character/" + characterId + "/Stats/Activities/?mode=0&count=" + PAGE_SIZE
                                + "&page=" + page)
                        .header("Authorization", "Bearer " + accessToken),
                new ParameterizedTypeReference<BungieEnvelope<ActivityHistoryDto>>() {
                });

        List<ActivityHistoryDto.ItemDto> items = response.activities();
        if (items == null || items.isEmpty()) {
            return new ActivityHistoryPage(List.of(), true);
        }
        List<HistoryActivity> activities = items.stream()
                .map(BungieActivityClient::historyActivity)
                .filter(Objects::nonNull)
                .toList();
        return new ActivityHistoryPage(activities, false);
    }

    /**
     * One activity's full report. It's public data, so no user token; asked of
     * stats.bungie.net because www redirects there over plain HTTP.
     */
    public PostGameReport fetchPostGameReport(String instanceId) {
        PostGameReportDto response = fetch(
                restClient.get()
                        .uri(statsBaseUrl + "/Platform/Destiny2/Stats/PostGameCarnageReport/" + instanceId + "/"),
                new ParameterizedTypeReference<BungieEnvelope<PostGameReportDto>>() {
                });

        ActivityDetails details = activityDetails(response.period(), response.activityDetails());
        if (details == null || response.entries() == null) {
            throw new BungieApiException("Post-game report is missing its instance ID, period, mode, "
                    + "directorActivityHash or player list", 200, SUCCESS, null, null);
        }
        return new PostGameReport(details, response.activityWasStartedFromBeginning(),
                response.entries().stream().map(BungieActivityClient::reportPlayer).toList());
    }

    /** The reply's Response, or a BungieApiException if there isn't a usable one. */
    private static <T> T fetch(RestClient.RequestHeadersSpec<?> request,
            ParameterizedTypeReference<BungieEnvelope<T>> type) {
        ResponseEntity<BungieEnvelope<T>> reply;
        try {
            reply = request.retrieve().toEntity(type);
        } catch (RestClientResponseException e) {
            // Not chained as the cause: its message carries Bungie's raw body.
            BungieEnvelope<?> body = errorBody(e);
            throw new BungieApiException("Bungie request failed", e.getStatusCode().value(),
                    body == null ? null : body.errorCode(),
                    body == null ? null : body.throttleSeconds(), null);
        } catch (RestClientException e) {
            throw new BungieApiException("Bungie request got no readable reply", null, null, null, e);
        }

        int status = reply.getStatusCode().value();
        BungieEnvelope<T> envelope = reply.getBody();
        if (envelope == null) {
            throw new BungieApiException("Bungie reply was empty", status, null, null, null);
        }
        boolean failed = envelope.errorCode() == null || envelope.errorCode() != SUCCESS;
        if (failed || envelope.response() == null) {
            throw new BungieApiException("Bungie reply was unsuccessful", status,
                    envelope.errorCode(), envelope.throttleSeconds(), null);
        }
        return envelope.response();
    }

    private static BungieEnvelope<?> errorBody(RestClientResponseException e) {
        try {
            return e.getResponseBodyAs(new ParameterizedTypeReference<BungieEnvelope<Object>>() {
            });
        } catch (RestClientException notJson) {
            return null;
        }
    }

    /** null, with a warning, for an item too incomplete to identify and classify. */
    private static HistoryActivity historyActivity(ActivityHistoryDto.ItemDto item) {
        ActivityDetails details = item == null ? null : activityDetails(item.period(), item.activityDetails());
        if (details == null) {
            log.warn("Skipping an activity history item with no instance ID, period, mode or directorActivityHash "
                    + "(instance ID: {})", instanceIdOf(item));
            return null;
        }
        return new HistoryActivity(details, stats(item.values()));
    }

    private static String instanceIdOf(ActivityHistoryDto.ItemDto item) {
        return item == null || item.activityDetails() == null ? null : item.activityDetails().instanceId();
    }

    /** null when any of the four fields every activity needs is missing. */
    private static ActivityDetails activityDetails(Instant period, ActivityHistoryDto.DetailsDto dto) {
        if (period == null || dto == null || dto.instanceId() == null || dto.mode() == null
                || dto.directorActivityHash() == null) {
            return null;
        }
        return new ActivityDetails(dto.instanceId(), period, dto.directorActivityHash(), dto.referenceId(),
                dto.mode(), dto.modes(), dto.isPrivate());
    }

    private static ReportPlayer reportPlayer(PostGameReportDto.EntryDto entry) {
        PostGameReportDto.UserInfoDto user = entry.player() == null ? null : entry.player().destinyUserInfo();
        PostGameReportDto.ExtendedDto extended = entry.extended();
        return new ReportPlayer(
                entry.characterId(),
                user == null ? null : user.membershipId(),
                user == null ? null : user.membershipType(),
                user == null ? null : displayName(user),
                entry.standing(),
                stats(entry.values()),
                stats(extended == null ? null : extended.values()),
                extended == null || extended.weapons() == null ? null : extended.weapons().stream()
                        .map(weapon -> new ReportWeapon(weapon.referenceId(), stats(weapon.values())))
                        .toList());
    }

    /** The Bungie global name, without its numeric code; the platform name if that's blank. */
    private static String displayName(PostGameReportDto.UserInfoDto user) {
        String global = user.bungieGlobalDisplayName();
        return global == null || global.isBlank() ? user.displayName() : global;
    }

    private static Map<String, BigDecimal> stats(Map<String, ActivityHistoryDto.StatDto> raw) {
        if (raw == null) {
            return Map.of();
        }
        return raw.entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue().basic() != null
                        && e.getValue().basic().value() != null)
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> e.getValue().basic().value()));
    }
}
