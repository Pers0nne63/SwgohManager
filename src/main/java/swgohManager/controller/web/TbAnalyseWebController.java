package swgohManager.controller.web;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import lombok.RequiredArgsConstructor;
import swgohManager.model.TerritoryBattle;
import swgohManager.repository.TbEventRepository;
import swgohManager.repository.TerritoryBattleRepository;
import swgohManager.service.TbAnalyseService;
import swgohManager.service.TbImportResultatService;
import swgohManager.service.TbMissionSpecialeService;
import swgohManager.service.TbPlanService;
import swgohManager.service.TbSyntheseService;

/**
 * Analyse BT (menu Suivi) : synthèse, analyse d'une BT, mission spéciale, résultats détaillés, carte des combats.
 * Les plans et les graphiques d'événements sont dans TbAdminWebController (/tb-admin).
 */
@Controller
@RequestMapping("/tb-analyse")
@RequiredArgsConstructor
public class TbAnalyseWebController {

    private static final int NB_PHASES = 6;
    private static final int SLOTS_PAR_PHASE = 48;   // 24 h / 30 min

    private final TbPlanService tbPlanService;
    private final TerritoryBattleRepository territoryBattleRepository;
    private final TbAnalyseService tbAnalyseService;
    private final TbMissionSpecialeService tbMissionSpecialeService;
    private final TbImportResultatService tbResultatService;
    private final TbSyntheseService tbSyntheseService;
    private final TbEventRepository tbEventRepository;

    @GetMapping
    public String page(@RequestParam(defaultValue = "synthese") String tab,
                       @RequestParam(required = false) Long tbId,
                       @RequestParam(required = false) Long msTbId,
                       @RequestParam(required = false) String msMission,
                       Model model) {
        // Nécessaire à l'affichage du « plan associé » (onglets Analyse BT et Résultats)
        model.addAttribute("plans", tbPlanService.getAllPlansAvecRounds());

        List<TerritoryBattle> territoryBattles = territoryBattleRepository.findAllByOrderByStartTimeDesc();
        model.addAttribute("territoryBattles", territoryBattles);
        model.addAttribute("activeTab", tab);
        model.addAttribute("tbIdSelectionnee", tbId);

        if (tbId != null) {
            var analyseJoueurs = tbAnalyseService.analyserTb(tbId);
            model.addAttribute("analyseJoueurs", analyseJoueurs);
            model.addAttribute("syntheseRounds", tbAnalyseService.calculerSyntheseRounds(analyseJoueurs));
            model.addAttribute("importResultats", tbResultatService.getResultatsImportForTb(tbId));
        }

        model.addAttribute("syntheseGlobale", tbSyntheseService.calculerSynthese());
        model.addAttribute("missionsSpeciales", TbMissionSpecialeService.MissionSpeciale.values());
        model.addAttribute("msTbIdSelectionnee", msTbId);
        model.addAttribute("msMissionSelectionnee", msMission);

        if (msTbId != null && msMission != null && !msMission.isBlank()) {
            try {
                TbMissionSpecialeService.MissionSpeciale mission = TbMissionSpecialeService.MissionSpeciale.valueOf(msMission);
                model.addAttribute("missionAnalyse", tbMissionSpecialeService.analyser(msTbId, mission));
            } catch (IllegalArgumentException ignored) {
                // mission inconnue, on n'affiche pas de résultat
            }
        }

        // Carte des combats : sa propre sélection de BT (par défaut la plus récente avec une date de début)
        if ("carte".equals(tab)) {
            TerritoryBattle tb = territoryBattles.stream()
                    .filter(t -> tbId != null ? Objects.equals(t.getId(), tbId) : t.getStartTime() != null)
                    .findFirst()
                    .orElse(null);
            model.addAttribute("carteTbId", tb != null ? tb.getId() : null);
            model.addAttribute("carteRounds", tb != null ? roundsAvecEvenements(tb) : List.of());
            model.addAttribute("carteNbRounds", NB_PHASES);
        }

        return "tb-analyse";
    }

    /** Rounds (1..6) pour lesquels la BT a au moins un événement de zone. */
    private List<Integer> roundsAvecEvenements(TerritoryBattle tb) {
        if (tb.getStartTime() == null) {
            return List.of();
        }
        Instant debut = tb.getStartTime();
        Instant fin = debut.plus(Duration.ofHours(NB_PHASES * 24L));
        return tbEventRepository.repartitionParTrancheEtZone(tb.getInstanceId(), debut, fin).stream()
                .map(r -> r.getSlot() / SLOTS_PAR_PHASE + 1)
                .filter(p -> p >= 1 && p <= NB_PHASES)
                .distinct()
                .sorted()
                .toList();
    }

    @GetMapping("/mission-detail")
    @ResponseBody
    public MissionDetailResponse missionDetail(@RequestParam Long tbId, @RequestParam String mission) {
        TbMissionSpecialeService.MissionSpeciale m = TbMissionSpecialeService.MissionSpeciale.valueOf(mission);
        var analyse = tbMissionSpecialeService.analyser(tbId, m);

        List<String> echec = analyse.joueursEnEchec().stream()
                .map(TbMissionSpecialeService.JoueurHistoriqueMission::playerName)
                .toList();
        List<String> nonTente = analyse.joueursNonTentes().stream()
                .map(TbMissionSpecialeService.JoueurHistoriqueMission::playerName)
                .toList();

        return new MissionDetailResponse(analyse.nbReussis(), analyse.nbEchecs(), analyse.nbNonTentes(), echec, nonTente);
    }

    public record MissionDetailResponse(
            long nbReussis,
            long nbEchecs,
            long nbNonTentes,
            List<String> joueursEnEchec,
            List<String> joueursNonTentes
    ) {}
}