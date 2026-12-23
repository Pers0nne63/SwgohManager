package swgohManager.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@Component
public class GuionbotClient {

    /** Logger dédié, redirigé vers un fichier dans logback-spring.xml. */
    private static final Logger ERREURS = LoggerFactory.getLogger("guionbot.erreurs");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RestClient restClient;
    private final boolean apiKeyConfigured;

    public GuionbotClient(@Value("${app.guionbot.base-url}") String baseUrl,
                          @Value("${app.guionbot.api-key:}") String apiKey,
                          @Value("${app.guionbot.timeout-seconds:180}") int timeoutSeconds) {
        this.apiKeyConfigured = apiKey != null && !apiKey.isBlank();

        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    /** Tableau de {mapStatId, playerStat[]} (cumul de toute la TB). */
    public JsonNode fetchMapStats() {
        return post("/tb-mapstats.php");
    }

    /** Objet guilde du jeu (profile, member, territoryBattleStatus, guildEvents...). */
    public JsonNode fetchGuild() {
        return post("/guild.php");
    }

    /** Tous les événements disponibles. */
    public JsonNode fetchTbEvents() {
        return fetchTbEvents(null);
    }

    /** Événements depuis l'instant donné ; null = pas de filtre. */
    public JsonNode fetchTbEvents(Instant depuis) {
        Map<String, Object> requete = depuis == null
                ? Map.of()
                : Map.of("earliest_timestamp", depuis.toEpochMilli());
        return post("/tb-events.php", requete);
    }

    private JsonNode post(String path) {
        return post(path, Map.of());   // envoie {}
    }

    private JsonNode post(String path, Map<String, Object> requete) {
        if (!apiKeyConfigured) {
            throw echec("Clé API guionbot absente : définir la variable d'environnement GUIONBOT_API_KEY", null);
        }
        try {
            JsonNode body = restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{}")
                    .retrieve()
                    .body(JsonNode.class);

            if (body == null || !body.path("success").asBoolean(false)) {
                throw echec("guionbot " + path + " : réponse en échec : "
                        + (body == null ? "corps vide" : texteErreur(body)), null);
            }
            return body.path("data");
        } catch (RestClientResponseException e) {
            String retryAfter = e.getResponseHeaders() != null
                    ? e.getResponseHeaders().getFirst("Retry-After") : null;
            throw echec("guionbot " + path + " : HTTP " + e.getStatusCode().value()
                    + (retryAfter != null ? " (Retry-After " + retryAfter + " s)" : "")
                    + " : " + texteErreur(e.getResponseBodyAsString(StandardCharsets.UTF_8)), e);
        } catch (RestClientException e) {
            // Timeout, réseau, réponse illisible
            ERREURS.error("guionbot {} : appel impossible", path, e);
            throw e;
        }
    }

    /** Journalise le message et construit l'exception à lever. */
    private IllegalStateException echec(String message, Throwable cause) {
        ERREURS.error(message);
        return new IllegalStateException(message, cause);
    }

    /** Champ "error" complet, qu'il soit un texte ou un objet ; sinon tout le JSON. */
    private static String texteErreur(JsonNode body) {
        JsonNode error = body.path("error");
        if (error.isMissingNode() || error.isNull()) {
            return body.toString();
        }
        return error.isTextual() ? error.asText() : error.toString();
    }

    /** Même chose à partir du corps brut (qui peut ne pas être du JSON). */
    private static String texteErreur(String corps) {
        if (corps == null || corps.isBlank()) {
            return "corps vide";
        }
        try {
            return texteErreur(MAPPER.readTree(corps));
        } catch (IOException e) {
            return corps;
        }
    }
}