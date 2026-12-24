package swgohManager.controller;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;
import swgohManager.client.GmailClient;
import swgohManager.service.GmailMfaService;

@RestController
@RequestMapping("/api/gmail")
@RequiredArgsConstructor
public class GmailController {

    private final GmailClient gmail;
    private final GmailMfaService mfaService;
    private volatile String state;

    @GetMapping("/connexion")
    public ResponseEntity<Void> connexion() {
        state = UUID.randomUUID().toString();
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(gmail.urlAutorisation(state))).build();
    }

    @GetMapping("/callback")
    public ResponseEntity<String> callback(@RequestParam String code,
                                           @RequestParam("state") String recu) throws IOException {
        if (state == null || !state.equals(recu)) {
            return ResponseEntity.badRequest().body("State invalide, relancer /api/gmail/connexion");
        }
        state = null;
        gmail.connecter(code);
        return ResponseEntity.ok("Gmail connecté");
    }

    /** Test : code reçu dans les 15 dernières minutes. */
    @GetMapping("/code")
    public ResponseEntity<String> code() throws IOException {
        return mfaService.dernierCode(Instant.now().minus(Duration.ofDays(2)))
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.status(HttpStatus.NOT_FOUND).body("Aucun code récent"));
    }
}