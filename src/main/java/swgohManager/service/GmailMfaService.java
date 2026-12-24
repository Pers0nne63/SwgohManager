package swgohManager.service;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;

import swgohManager.client.GmailClient;

@Service
public class GmailMfaService {

    private final GmailClient gmail;
    private final String requete;
    private final Pattern regexCode;

    public GmailMfaService(GmailClient gmail,
                           @Value("${app.gmail.requete}") String requete,
                           @Value("${app.gmail.regex-code}") String regex) {
        this.gmail = gmail;
        this.requete = requete;
        this.regexCode = Pattern.compile(regex);
    }

    /** Code du mail EA le plus récent reçu après "depuis", lu dans l'objet. */
    public Optional<String> dernierCode(Instant depuis) throws IOException {
        String token = gmail.accessToken();
        for (JsonNode ref : gmail.lister(token, requete).path("messages")) {
            JsonNode mail = gmail.lire(token, ref.path("id").asText());
            if (mail.path("internalDate").asLong() < depuis.toEpochMilli()) {
                continue;
            }
            for (JsonNode entete : mail.path("payload").path("headers")) {
                if ("Subject".equalsIgnoreCase(entete.path("name").asText())) {
                    Matcher m = regexCode.matcher(entete.path("value").asText());
                    if (m.find()) {
                        return Optional.of(m.group(1));
                    }
                }
            }
        }
        return Optional.empty();
    }
}