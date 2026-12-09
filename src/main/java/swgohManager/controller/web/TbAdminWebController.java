package swgohManager.controller.web;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import lombok.RequiredArgsConstructor;
import swgohManager.model.TbPlaneteReference;
import swgohManager.model.TerritoryBattle;
import swgohManager.repository.TbEventRepository;
import swgohManager.repository.TbPlaneteReferenceRepository;
import swgohManager.repository.TerritoryBattleRepository;
import swgohManager.service.TbPlanService;

/**
 * Administration des BT : modèles de plans, affectation des plans aux BT,
 * analyse des événements de zone (fréquence d'appel de l'API, répartition par type).
 * Remplace TbPlanWebController (onglets modèles / affectations) et TbEventAnalyseWebController (/tb-events).
 */
@Controller
@RequestMapping("/tb-admin")
@RequiredArgsConstructor
public class TbAdminWebController {

    private static final int NB_PHASES = 6;
    private static final int SLOTS_PAR_PHASE = 48;                  // 24 h / 30 min
    private static final int NB_SLOTS = NB_PHASES * SLOTS_PAR_PHASE;
    private static final long SLOT_MS = 30L * 60 * 1000;
    // Zones de la TB Rise of the Empire : seules celles-ci correspondent au référentiel des planètes
    private static final Pattern ZONE_ROTE = Pattern.compile("^tb3_mixed_phase(\\d+)_conflict(\\d+)(_bonus)?$");

    private final TbPlanService tbPlanService;
    private final TerritoryBattleRepository territoryBattleRepository;
    private final TbEventRepository tbEventRepository;
    private final TbPlaneteReferenceRepository tbPlaneteReferenceRepository;

    /** Nombre d'événements d'un type dans une tranche de 30 min. */
    public record Cellule(int slot, String type, long nb) {}

    /** Nombre d'événements d'une zone dans une tranche de 30 min. */
    public record CelluleZone(int slot, String zoneId, long nb) {}

    /** Trou de collecte : points de zone perdus entre deux événements connus. */
    public record TrouZone(String zoneId, long debutMs, long finMs, long pointsManquants) {}

    /** Premier événement connu d'une zone (pointsAvant > 0 : le début de la zone a été perdu). */
    public record DebutZone(String zoneId, long debutMs, long pointsAvant) {}

    /** Données JSON passées au JavaScript de l'onglet Événements. */
    public record Analyse(long debutMs, long slotMs, int nbSlots, int slotsParPhase,
                          List<Cellule> cellules, List<CelluleZone> cellulesZone,
                          List<TrouZone> trous, List<DebutZone> debutsZones,
                          Map<String, String> nomsZones) {}

    @GetMapping
    public String page(@RequestParam(defaultValue = "modeles") String tab,
                       @RequestParam(required = false) Long tbId,
                       Model model) {
        // Plans
        model.addAttribute("plans", tbPlanService.getAllPlansAvecRounds());
        model.addAttribute("libellesPlanetes", tbPlanService.getLibellesPlanetes());
        model.addAttribute("optionsLs", tbPlanService.getOptionsLs());
        model.addAttribute("optionsDs", tbPlanService.getOptionsDs());
        model.addAttribute("optionsMix", tbPlanService.getOptionsMix());
        model.addAttribute("optionZeffo", tbPlanService.getZeffo().orElse(null));
        model.addAttribute("optionMandalore", tbPlanService.getMandalore().orElse(null));
        model.addAttribute("rounds", List.of(1, 2, 3, 4, 5, 6));

        List<TerritoryBattle> tbs = territoryBattleRepository.findAllByOrderByStartTimeDesc();
        model.addAttribute("territoryBattles", tbs);
        model.addAttribute("activeTab", tab);

        // Événements : calculés uniquement pour l'onglet concerné
        if ("evenements".equals(tab)) {
            // Sans paramètre : la TB la plus récente qui a une date de début
            TerritoryBattle tb = tbs.stream()
                    .filter(t -> tbId != null ? Objects.equals(t.getId(), tbId) : t.getStartTime() != null)
                    .findFirst()
                    .orElse(null);
            model.addAttribute("tbIdSelectionnee", tb != null ? tb.getId() : null);

            if (tb != null && tb.getStartTime() != null) {
                String instanceId = tb.getInstanceId();
                Instant debut = tb.getStartTime();
                Instant fin = debut.plus(Duration.ofHours(NB_PHASES * 24L));

                List<Cellule> cellules = tbEventRepository.repartitionParTrancheEtType(instanceId, debut, fin).stream()
                        .map(r -> new Cellule(r.getSlot(), r.getType(), r.getNb()))
                        .toList();
                List<CelluleZone> cellulesZone = tbEventRepository.repartitionParTrancheEtZone(instanceId, debut, fin).stream()
                        .map(r -> new CelluleZone(r.getSlot(), r.getZoneId(), r.getNb()))
                        .toList();
                List<TrouZone> trous = tbEventRepository.findTrousByInstanceId(instanceId).stream()
                        .map(r -> new TrouZone(r.getZoneId(), r.getDebutMs(), r.getFinMs(), r.getPointsManquants()))
                        .toList();
                List<DebutZone> debutsZones = tbEventRepository.findDebutsConnusByInstanceId(instanceId).stream()
                        .map(r -> new DebutZone(r.getZoneId(), r.getDebutMs(), r.getPointsAvant()))
                        .toList();

                model.addAttribute("analyse", new Analyse(debut.toEpochMilli(), SLOT_MS, NB_SLOTS, SLOTS_PAR_PHASE,
                        cellules, cellulesZone, trous, debutsZones, nomsPlanetes(cellulesZone)));
                model.addAttribute("nbEvenements", cellules.stream().mapToLong(Cellule::nb).sum());
            }
        }
        return "tb-admin";
    }

    @PostMapping("/ajouter")
    public String ajouter(@RequestParam String nom,
                          @RequestParam Integer etoilesCibles,
                          @RequestParam Map<String, String> allParams) {
        List<TbPlanService.RoundInput> rounds = new ArrayList<>();
        for (int r = 1; r <= 6; r++) {
            Long ls = parseLong(allParams.get("round" + r + "_ls"));
            Long ds = parseLong(allParams.get("round" + r + "_ds"));
            Long mix = parseLong(allParams.get("round" + r + "_mix"));
            Long zeffo = parseLong(allParams.get("round" + r + "_zeffo"));
            Long mandalore = parseLong(allParams.get("round" + r + "_mandalore"));
            rounds.add(new TbPlanService.RoundInput(r, ls, ds, mix, zeffo, mandalore));
        }
        tbPlanService.creerPlan(nom, etoilesCibles, rounds);
        return "redirect:/tb-admin?tab=modeles";
    }

    @PostMapping("/supprimer/{id}")
    public String supprimer(@PathVariable Long id) {
        tbPlanService.supprimerPlan(id);
        return "redirect:/tb-admin?tab=modeles";
    }

    @PostMapping("/assigner")
    public String assignerPlan(@RequestParam Long tbId, @RequestParam(required = false) Long planId) {
        territoryBattleRepository.findById(tbId).ifPresent(tb -> {
            tb.setPlanId(planId);
            territoryBattleRepository.save(tb);
        });
        return "redirect:/tb-admin?tab=affectations";
    }

    private Long parseLong(String v) {
        if (v == null || v.isBlank()) return null;
        try { return Long.parseLong(v); } catch (NumberFormatException e) { return null; }
    }

    /** zoneId (ex. tb3_mixed_phase03_conflict01_bonus) -> nom court de la planète (ex. Zeffo), d'après le référentiel. */
    private Map<String, String> nomsPlanetes(List<CelluleZone> cellulesZone) {
        Map<String, String> parEmplacement = new HashMap<>();
        for (TbPlaneteReference r : tbPlaneteReferenceRepository.findAll()) {
            parEmplacement.put(cle(r.getPhase(), r.getConflict(), Boolean.TRUE.equals(r.getBonus())),
                    nomCourt(r.getPlaneteName()));
        }
        Map<String, String> noms = new HashMap<>();
        for (String zoneId : cellulesZone.stream().map(CelluleZone::zoneId).distinct().toList()) {
            Matcher m = ZONE_ROTE.matcher(zoneId);
            if (!m.matches()) {
                continue;
            }
            String nom = parEmplacement.get(cle(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), m.group(3) != null));
            if (nom != null) {
                noms.put(zoneId, nom);
            }
        }
        return noms;
    }

    private static String cle(Integer phase, Integer conflict, boolean bonus) {
        return phase + "-" + conflict + "-" + bonus;
    }

    /** "R7 - Kashyyyk" -> "Kashyyyk" ; "Zeffo" (sans préfixe) reste "Zeffo". */
    private static String nomCourt(String nom) {
        if (nom == null) {
            return null;
        }
        int i = nom.indexOf(" - ");
        return (i >= 0 ? nom.substring(i + 3) : nom).trim();
    }
}