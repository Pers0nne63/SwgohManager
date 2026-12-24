package swgohManager.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import com.fasterxml.jackson.databind.JsonNode;

@Component
public class GmailClient {

    private static final String REDIRECT = "http://localhost:8080/api/gmail/callback";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String API = "https://gmail.googleapis.com/gmail/v1/users/me/messages";

    private final RestClient http = RestClient.create();
    private final String clientId;
    private final String clientSecret;
    private final Path tokenFile;

    public GmailClient(@Value("${app.gmail.client-id}") String clientId,
                       @Value("${app.gmail.client-secret}") String clientSecret,
                       @Value("${app.gmail.token-file}") Path tokenFile) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.tokenFile = tokenFile;
    }

    public String urlAutorisation(String state) {
        return UriComponentsBuilder.fromUriString("https://accounts.google.com/o/oauth2/v2/auth")
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", REDIRECT)
                .queryParam("response_type", "code")
                .queryParam("scope", "https://www.googleapis.com/auth/gmail.readonly")
                .queryParam("access_type", "offline")
                .queryParam("prompt", "consent")
                .queryParam("state", state)
                .encode().toUriString();
    }

    /** Échange le code OAuth contre un refresh token, conservé sur disque. */
    public void connecter(String code) throws IOException {
        MultiValueMap<String, String> form = formulaire("authorization_code");
        form.add("code", code);
        form.add("redirect_uri", REDIRECT);
        String refresh = token(form).path("refresh_token").asText("");
        if (refresh.isEmpty()) {
            throw new IllegalStateException("Google n'a pas renvoyé de refresh token");
        }
        if (tokenFile.getParent() != null) {
            Files.createDirectories(tokenFile.getParent());
        }
        Files.writeString(tokenFile, refresh);
    }

    public String accessToken() throws IOException {
        if (!Files.exists(tokenFile)) {
            throw new IllegalStateException("Gmail non connecté : passer par /api/gmail/connexion");
        }
        MultiValueMap<String, String> form = formulaire("refresh_token");
        form.add("refresh_token", Files.readString(tokenFile).trim());
        return token(form).path("access_token").asText();
    }

    public JsonNode lister(String accessToken, String requete) {
        return http.get().uri(API + "?q={q}&maxResults=5", requete)
                .headers(h -> h.setBearerAuth(accessToken))
                .retrieve().body(JsonNode.class);
    }

    public JsonNode lire(String accessToken, String id) {
        return http.get().uri(API + "/{id}?format=full", id)
                .headers(h -> h.setBearerAuth(accessToken))
                .retrieve().body(JsonNode.class);
    }

    private MultiValueMap<String, String> formulaire(String grantType) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("grant_type", grantType);
        return form;
    }

    private JsonNode token(MultiValueMap<String, String> form) {
        return http.post().uri(TOKEN_URL)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve().body(JsonNode.class);
    }
}