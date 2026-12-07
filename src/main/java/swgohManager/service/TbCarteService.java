package swgohManager.service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import swgohManager.model.TerritoryBattle;
import swgohManager.repository.TbEventRepository;
import swgohManager.repository.TerritoryBattleRepository;

@Service
@RequiredArgsConstructor
@Slf4j
public class TbCarteService {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MissionPos(String planet,
                             @JsonProperty("planet_name") String planetName,
                             @JsonProperty("conflict_id") String conflictId,
                             @JsonProperty("zone_id") String zoneId,
                             String kind,
                             List<Double> screen) {}

    /** nbReussis : membres ayant réussi sur le round ; listes de noms vides pour les noeuds hors combat/covert. */
    public record Marqueur(String zoneId, String kind, double x, double y,
                           long nbReussis, List<String> partiels, List<String> absents) {}

    public record PlaneteCarte(String planetName, String conflictId, int phase, String fond, List<Marqueur> marqueurs) {}

    public record CarteRound(int nbMembres, List<PlaneteCarte> planetes) {}

    private static final Pattern PHASE = Pattern.compile("_phase(\\d+)_");
    private static final int NB_ROUNDS = 6;
    private static final Set<String> KINDS_COMBAT = Set.of("character", "fleet", "special");
    /** planet_name du mapping -> nom du fichier de fond, quand ils diffèrent. */
    private static final Map<String, String> NOMS_FOND = Map.of("kashyyk", "kashyyyk");
	/** Les TB démarrées à partir de cette date utilisent dateArrivee / dateDepart. */
    private static final Instant DEBUT_SUIVI_MEMBRES = Instant.parse("2026-12-07T00:00:00Z");

    private final ObjectMapper objectMapper;
    private final TbEventRepository tbEventRepository;
    private final TerritoryBattleRepository territoryBattleRepository;

    private List<MissionPos> mapping = List.of();

    @PostConstruct
    void charger() throws IOException {
        try (var in = new ClassPathResource("tb/rote_mission_map.json").getInputStream()) {
            mapping = objectMapper.readValue(in, new TypeReference<List<MissionPos>>() {});
        }
        log.info("Carte des missions chargée : {} zones", mapping.size());
    }

    /** Carte d'un round (= 24 h depuis le début de la TB) : planètes ayant des événements et participation par noeud. */
    public CarteRound carte(Long tbId, int round) {
        TerritoryBattle tb = territoryBattleRepository.findById(tbId).orElseThrow();
        if (tb.getStartTime() == null || round < 1 || round > NB_ROUNDS) {
            return new CarteRound(0, List.of());
        }
        Instant debut = tb.getStartTime().plus(Duration.ofHours(24L * (round - 1)));
        Instant fin = debut.plus(Duration.ofHours(24));
        String instanceId = tb.getInstanceId();

        Set<String> planetesActives = new HashSet<>(tbEventRepository.findZonesActivesSurPeriode(instanceId, debut, fin));
        
		boolean suivi = !tb.getStartTime().isBefore(DEBUT_SUIVI_MEMBRES);
        List<TbEventRepository.MembreProjection> membres =
                tbEventRepository.findMembresGuilde(instanceId, debut, fin, suivi);
				
        Map<String, List<TbEventRepository.ParticipationProjection>> parZone = tbEventRepository
                .findParticipationsSurPeriode(instanceId, debut, fin).stream()
                .collect(Collectors.groupingBy(TbEventRepository.ParticipationProjection::getSourceZoneId));

        Set<String> connues = mapping.stream().map(MissionPos::zoneId).collect(Collectors.toSet());
        parZone.keySet().stream().filter(z -> !connues.contains(z))
                .forEach(z -> log.warn("tb-carte : zone {} absente du mapping", z));

        Map<String, List<MissionPos>> parPlanete = new LinkedHashMap<>();
        for (MissionPos m : mapping) {
            if (planetesActives.contains(m.conflictId())) {
                parPlanete.computeIfAbsent(m.conflictId(), k -> new ArrayList<>()).add(m);
            }
        }

        List<PlaneteCarte> planetes = new ArrayList<>();
        for (Map.Entry<String, List<MissionPos>> e : parPlanete.entrySet()) {
            String nom = e.getValue().get(0).planetName();
            Matcher p = PHASE.matcher(e.getKey());
            int phase = p.find() ? Integer.parseInt(p.group(1)) : 0;
            List<Marqueur> marqueurs = e.getValue().stream()
                    .map(m -> marqueur(m, parZone.getOrDefault(m.zoneId(), List.of()), membres))
                    .toList();
            planetes.add(new PlaneteCarte(nom, e.getKey(), phase,
                    "tex.territory_backdrop_tb3_" + NOMS_FOND.getOrDefault(nom, nom), marqueurs));
        }
        return new CarteRound(membres.size(), planetes);
    }

    private Marqueur marqueur(MissionPos m, List<TbEventRepository.ParticipationProjection> participations,
                              List<TbEventRepository.MembreProjection> membres) {
        Set<String> reussis = new HashSet<>();
        Set<String> partiels = new HashSet<>();
        for (var p : participations) {
            if (Boolean.TRUE.equals(p.getReussi())) {
                reussis.add(p.getAuthorId());
            } else if (Boolean.TRUE.equals(p.getPartiel())) {
                partiels.add(p.getAuthorId());
            }
        }
        boolean combat = KINDS_COMBAT.contains(m.kind());
        long nbReussis = 0;
        List<String> listePartiels = new ArrayList<>();
        List<String> absents = new ArrayList<>();
        for (var j : membres) {                       // membres déjà triés par nom
            String id = j.getPlayerId();
            if (reussis.contains(id)) {
                nbReussis++;
                continue;
            }
            if (!combat) {
                continue;
            }
            String nom = j.getPlayerName() != null ? j.getPlayerName() : id;
            (partiels.contains(id) ? listePartiels : absents).add(nom);
        }
        return new Marqueur(m.zoneId(), m.kind(), m.screen().get(0), m.screen().get(1),
                nbReussis, listePartiels, absents);
    }
}