package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * The only component that speaks HTTP to Bungie for the Destiny manifest. It
 * only fetches and translates: no retries, no storage. The world-content file
 * is about 400 MB, so it is parsed as it streams in and never held whole.
 */
@Component
public class BungieManifestClient {

    private static final String ITEM_SECTION = "DestinyInventoryItemDefinition";
    private static final int WEAPON = 3;

    private final RestClient restClient;
    private final String baseUrl;
    private final long maxBytes;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BungieManifestClient(
            @Value("${bungie.base-url:https://www.bungie.net}") String baseUrl,
            @Value("${BUNGIE_API_KEY}") String apiKey,
            @Value("${bungie.manifest.max-uncompressed-bytes:600000000}") long maxBytes,
            @Value("${bungie.manifest.connect-timeout:10s}") Duration connectTimeout,
            @Value("${bungie.manifest.read-timeout:60s}") Duration readTimeout) {
        this.baseUrl = baseUrl;
        this.maxBytes = maxBytes;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader("X-API-Key", apiKey)
                .build();
    }

    public DestinyManifest fetchManifest() {
        ManifestDto manifest = BungieActivityClient.fetch(
                restClient.get().uri(baseUrl + "/Platform/Destiny2/Manifest/"),
                new ParameterizedTypeReference<BungieEnvelope<ManifestDto>>() {
                });
        String path = manifest.jsonWorldContentPaths() == null ? null : manifest.jsonWorldContentPaths().get("en");
        if (manifest.version() == null || manifest.version().isBlank() || path == null) {
            throw new BungieApiException("Manifest is missing its version or English content path",
                    200, null, null, null);
        }
        return new DestinyManifest(manifest.version(), path);
    }

    /**
     * Every weapon in the world-content file. Not fetched with RestClient,
     * which reads the rest of a reply before closing it: an abandoned download
     * must be cut off instead.
     */
    public List<ManifestWeapon> fetchWeapons(String contentPath) {
        URI url = URI.create(baseUrl).resolve(contentPath);
        if (!"https".equalsIgnoreCase(url.getScheme())) {
            throw new BungieApiException("Refusing a manifest URL that isn't HTTPS", null, null, null, null);
        }
        try {
            HttpURLConnection connection = (HttpURLConnection) url.toURL().openConnection();
            connection.setConnectTimeout((int) connectTimeout.toMillis());
            connection.setReadTimeout((int) readTimeout.toMillis());
            connection.setRequestProperty("Accept-Encoding", "gzip");
            try {
                int status = connection.getResponseCode();
                if (status != HttpURLConnection.HTTP_OK) {
                    throw new BungieApiException("Manifest download failed", status, null, null, null);
                }
                InputStream raw = connection.getInputStream();
                InputStream body = "gzip".equalsIgnoreCase(connection.getContentEncoding())
                        ? new GZIPInputStream(raw)
                        : raw;
                try (InputStream capped = new CappedInputStream(body, maxBytes)) {
                    return parseWeapons(capped);
                }
            } finally {
                connection.disconnect();
            }
        } catch (IOException e) {
            throw new BungieApiException("Manifest download failed", null, null, null, e);
        }
    }

    /** Reads to the end of the file, so a truncated one is never taken as complete. */
    private List<ManifestWeapon> parseWeapons(InputStream content) throws IOException {
        List<ManifestWeapon> weapons = new ArrayList<>();
        try (JsonParser parser = objectMapper.createParser(content)) {
            require(parser.nextToken() == JsonToken.START_OBJECT);
            while (parser.nextToken() == JsonToken.FIELD_NAME) {
                boolean items = ITEM_SECTION.equals(parser.currentName());
                require(parser.nextToken() == JsonToken.START_OBJECT);
                if (!items) {
                    parser.skipChildren();
                    continue;
                }
                while (parser.nextToken() == JsonToken.FIELD_NAME) {
                    parser.nextToken();
                    ItemDefinitionDto item = parser.readValueAs(ItemDefinitionDto.class);
                    if (item.itemType() != null && item.itemType() == WEAPON) {
                        weapons.add(weapon(item));
                    }
                }
            }
            require(parser.currentToken() == JsonToken.END_OBJECT);
        }
        // An empty result would retire every stored weapon; it means the file's shape changed.
        require(!weapons.isEmpty());
        return weapons;
    }

    private static void require(boolean expected) {
        if (!expected) {
            throw new BungieApiException("Manifest content is not in the expected shape", 200, null, null, null);
        }
    }

    private static ManifestWeapon weapon(ItemDefinitionDto item) {
        require(item.hash() != null);
        ItemDefinitionDto.DisplayPropertiesDto display = item.displayProperties();
        return new ManifestWeapon(
                item.hash(),
                display == null || display.name() == null ? "" : display.name(),
                display == null ? null : display.icon(),
                item.itemTypeDisplayName(),
                item.defaultDamageType(),
                item.inventory() == null ? null : item.inventory().tierType());
    }

    /** Fails the read once more than the allowed number of bytes has come through. */
    private static final class CappedInputStream extends FilterInputStream {

        private long remaining;

        private CappedInputStream(InputStream in, long maxBytes) {
            super(in);
            this.remaining = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                count(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) {
                count(read);
            }
            return read;
        }

        private void count(int bytes) throws IOException {
            remaining -= bytes;
            if (remaining < 0) {
                throw new IOException("Manifest is larger than the allowed size");
            }
        }
    }
}
