package swgohManager.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import swgohManager.client.dto.GuildResponse;
import swgohManager.model.Guildes;
import swgohManager.model.Joueur;
import swgohManager.repository.GuildesRepository;
import swgohManager.repository.JoueurRepository;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.time.Instant;


@Service
@RequiredArgsConstructor
@Slf4j
public class GuildeService {

    private final GuildesRepository guildeRepository;
    private final JoueurRepository joueurRepository;

    @Value("${swgoh.guild.id}")
    private String guildId;

    @Transactional
    public String synchroniserGuilde(GuildResponse response) {
        if (response == null || response.guild() == null) {
            return "Aucune donnée de guilde";
        }

        List<GuildResponse.Member> membres = response.guild().member();
        if (membres == null || membres.isEmpty()) {
            return "Aucun membre trouvé";
        }

        // 1. Enregistrer ou mettre à jour la Guilde
        Guildes guilde = guildeRepository.findByGuildId(guildId)
                .orElseGet(() -> Guildes.builder().guildId(guildId).build());
        
        // (Optionnel) Si ton API te renvoie le nom de la guilde, tu peux le setter ici
        guilde.setName(response.guild().profile().name()); 
        guilde.setMemberCount(membres.size());
        guilde.setGP(response.guild().profile().guildGalacticPower());
        guildeRepository.deleteByGuildId(guildId);
        guildeRepository.flush();
        guildeRepository.save(guilde);

        // 2. Mettre à jour la présence des joueurs
        Set<String> playerIdsPresents = membres.stream()
                .map(GuildResponse.Member::playerId)
                .collect(Collectors.toSet());

        Instant maintenant = Instant.now();

        for (String pid : playerIdsPresents) {
            Joueur existant = joueurRepository.findByPlayerId(pid).orElse(null);
            boolean arrive = existant == null || !existant.isPresentInGuild();
            Joueur joueur = existant != null ? existant : Joueur.builder().playerId(pid).build();

            if (arrive) {
                joueur.setDateArrivee(maintenant);
                joueur.setDateDepart(null);
            }
            joueur.setGuildId(guildId);
            joueur.setPresentInGuild(true);
            joueurRepository.save(joueur);
        }

        // 3. Marquer comme absents ceux qui ont quitté la guilde
        List<Joueur> devenusAbsents = joueurRepository.findAllByPresentInGuildTrue().stream()
                .filter(j -> !playerIdsPresents.contains(j.getPlayerId()))
                .toList();

        devenusAbsents.forEach(j -> {
            j.setPresentInGuild(false);
            j.setDateDepart(maintenant);
        });
        joueurRepository.saveAll(devenusAbsents);

        return String.format("Guilde synchronisée : %d membres actifs, %d partis", 
                playerIdsPresents.size(), devenusAbsents.size());
    }
}