package swgohManager.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import swgohManager.controller.dto.RosterBaseIdProgressProjection;
import swgohManager.model.FarmPlan;
import swgohManager.model.PlayerPdfActuel;
import swgohManager.model.PlayerPdfHistorique;
import swgohManager.model.SyncExecution;
import swgohManager.repository.ExternalRosterUnitActuelRepository;
import swgohManager.repository.FarmPlanRepository;
import swgohManager.repository.PlayerPdfActuelRepository;
import swgohManager.repository.PlayerPdfHistoriqueRepository;
import swgohManager.repository.RosterUnitActuelRepository;
import swgohManager.repository.SyncExecutionRepository;

@Service
@RequiredArgsConstructor
public class FarmPlanProgressService {

    /** Libellé de la colonne regroupant les lignes du plan sans tag. */
    public static final String SANS_TAG = "Sans tag";

    private final FarmPlanRepository farmPlanRepository;
    private final RosterUnitActuelRepository rosterUnitActuelRepository;
    private final ExternalRosterUnitActuelRepository externalRosterUnitActuelRepository;
    private final SyncExecutionRepository syncExecutionRepository;
    private final PlayerPdfActuelRepository playerPdfActuelRepository;
    private final PlayerPdfHistoriqueRepository playerPdfHistoriqueRepository;
    private final FarmPlanCalculationService farmPlanCalculationService;

    public record DetailRow(String baseId, String nomUnite, Integer etoilesCible, Integer etoilesActuelles,
            Integer relicCible, Integer relicActuel, boolean atteint, String tag) {}
    public record PlayerFarmProgress(int atteint, int total, Double pourcentage, List<DetailRow> details) {}
    public record PointProgression(Instant date, Double pourcentage) {}

    /**
     * Progression par tag du plan commun.
     * @param tags         tags distincts du plan (ordre d'affichage des colonnes)
     * @param pourcentages playerId -> (tag -> % de progression)
     */
    public record ProgressionParTag(List<String> tags, Map<String, Map<String, Double>> pourcentages) {}

    private List<RosterBaseIdProgressProjection> rosterProgress(String playerId, Portee portee) {
        return portee == Portee.GUILDE
                ? rosterUnitActuelRepository.findMaxEtoilesRelicByBaseId(playerId)
                : externalRosterUnitActuelRepository.findMaxEtoilesRelicByBaseId(playerId);
    }

    public PlayerFarmProgress getProgression(String playerId, Portee portee) {
        return convertir(calculer(playerId, portee));
    }

    /** Persistance avec historique — réservée à la guilde, pas d'équivalent externe. */
    @Transactional
    public void calculerEtEnregistrer(String playerId, Long idSync) {
        PlayerFarmProgress progress = convertir(calculer(playerId, Portee.GUILDE));
        persister(playerId, idSync, progress);
    }

    /** Variante rapide pour la synchro de masse : plans et unitMap déjà chargés une fois pour tout le lot. */
    @Transactional
    public void calculerEtEnregistrer(String playerId, Long idSync, List<FarmPlan> plans, Map<String, String> unitMap) {
        FarmPlanCalculationService.FarmProgress raw =
                farmPlanCalculationService.calculer(plans, rosterProgress(playerId, Portee.GUILDE), unitMap);
        PlayerFarmProgress progress = convertir(raw);
        persister(playerId, idSync, progress);
    }

    private void persister(String playerId, Long idSync, PlayerFarmProgress progress) {
        PlayerPdfActuel existant = playerPdfActuelRepository.findByPlayerId(playerId).orElse(null);

        if (existant != null) {
            playerPdfHistoriqueRepository.save(PlayerPdfHistorique.builder()
                    .playerId(existant.getPlayerId())
                    .atteint(existant.getAtteint())
                    .total(existant.getTotal())
                    .pourcentage(existant.getPourcentage())
                    .idSync(existant.getIdSync())
                    .build());
        } else {
            existant = new PlayerPdfActuel();
            existant.setPlayerId(playerId);
        }

        existant.setAtteint(progress.atteint());
        existant.setTotal(progress.total());
        existant.setPourcentage(progress.pourcentage());
        existant.setIdSync(idSync);

        playerPdfActuelRepository.save(existant);
    }

    public Map<String, Double> getPourcentagesPourJoueurs(List<String> playerIds) {
        return playerPdfActuelRepository.findByPlayerIdIn(playerIds).stream()
                .collect(Collectors.toMap(PlayerPdfActuel::getPlayerId, PlayerPdfActuel::getPourcentage));
    }

    /**
     * Calcul à la volée du % de progression par tag pour chaque joueur donné.
     * Les plans sont chargés une seule fois ; une requête roster par joueur.
     */
    @Transactional(readOnly = true)
    public ProgressionParTag getProgressionParTag(List<String> playerIds) {
        List<FarmPlan> plans = farmPlanRepository.findAll();
        if (plans.isEmpty()) {
            return new ProgressionParTag(List.of(), Map.of());
        }

        // "Sans tag" toujours en dernier, le reste par ordre alphabétique
        List<String> tags = plans.stream()
                .map(p -> cleTag(p.getTag()))
                .distinct()
                .sorted(Comparator.comparing((String t) -> SANS_TAG.equals(t))
                        .thenComparing(String.CASE_INSENSITIVE_ORDER))
                .toList();

        Map<String, Map<String, Double>> resultat = new HashMap<>();
        for (String playerId : playerIds) {
            // unitMap vide : seuls les % nous intéressent, inutile de charger les libellés
            FarmPlanCalculationService.FarmProgress raw =
                    farmPlanCalculationService.calculer(plans, rosterProgress(playerId, Portee.GUILDE), Map.of());

            Map<String, int[]> compteurs = new HashMap<>(); // tag -> [atteint, total]
            for (FarmPlanCalculationService.DetailRow d : raw.details()) {
                int[] c = compteurs.computeIfAbsent(cleTag(d.tag()), k -> new int[2]);
                c[1]++;
                if (d.atteint()) {
                    c[0]++;
                }
            }

            Map<String, Double> pctParTag = new HashMap<>();
            compteurs.forEach((tag, c) -> pctParTag.put(tag, 100.0 * c[0] / c[1]));
            resultat.put(playerId, pctParTag);
        }
        return new ProgressionParTag(tags, resultat);
    }

    private static String cleTag(String tag) {
        return (tag == null || tag.isBlank()) ? SANS_TAG : tag.trim();
    }

    public PlayerFarmProgress getProgressionPersistee(String playerId) {
        return playerPdfActuelRepository.findByPlayerId(playerId)
                .map(p -> new PlayerFarmProgress(
                        p.getAtteint() != null ? p.getAtteint() : 0,
                        p.getTotal() != null ? p.getTotal() : 0,
                        p.getPourcentage(),
                        List.of()))
                .orElse(new PlayerFarmProgress(0, 0, null, List.of()));
    }

    public List<PointProgression> getProgressionDansLeTempsPersistee(String playerId) {
        List<PlayerPdfHistorique> histo = playerPdfHistoriqueRepository.findByPlayerIdOrderByIdSyncAsc(playerId);
        Optional<PlayerPdfActuel> actuelOpt = playerPdfActuelRepository.findByPlayerId(playerId);

        Map<Long, Double> pourcentageParSync = new LinkedHashMap<>();
        for (PlayerPdfHistorique h : histo) {
            pourcentageParSync.put(h.getIdSync(), h.getPourcentage());
        }
        actuelOpt.ifPresent(a -> pourcentageParSync.put(a.getIdSync(), a.getPourcentage()));

        if (pourcentageParSync.isEmpty()) {
            return List.of();
        }

        Map<Long, Instant> dateParSync = new HashMap<>();
        for (SyncExecution se : syncExecutionRepository.findAllById(pourcentageParSync.keySet())) {
            dateParSync.put(se.getIdSync(), se.getDateSync());
        }

        return pourcentageParSync.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> new PointProgression(dateParSync.get(e.getKey()), e.getValue()))
                .toList();
    }

    private FarmPlanCalculationService.FarmProgress calculer(String playerId, Portee portee) {
        return farmPlanCalculationService.calculer(farmPlanRepository.findAll(), rosterProgress(playerId, portee));
    }

    private PlayerFarmProgress convertir(FarmPlanCalculationService.FarmProgress p) {
        List<DetailRow> details = p.details().stream()
        		.map(d -> new DetailRow(d.baseId(), d.nomUnite(), d.etoilesCible(), d.etoilesActuelles(),
        		        d.relicCible(), d.relicActuel(), d.atteint(), d.tag()))
                .toList();
        return new PlayerFarmProgress(p.atteint(), p.total(), p.pourcentage(), details);
    }

    /** Nettoyage propre à la guilde (l'externe a sa purge dédiée). */
    @Transactional
    public void nettoyerJoueursInactifs(List<String> joueursActifs) {
        if (!joueursActifs.isEmpty()) {
            playerPdfActuelRepository.deleteByPlayerIdNotIn(joueursActifs);
            playerPdfActuelRepository.flush();
        }
    }
}