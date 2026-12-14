package swgohManager.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import swgohManager.model.Joueur;
import swgohManager.model.TbPlaneteReference;
import swgohManager.model.TerritoryBattle;
import swgohManager.repository.JoueurRepository;
import swgohManager.repository.TbMembreRepository;
import swgohManager.repository.TbMembreRepository.LigneProjection;
import swgohManager.repository.TbPlaneteReferenceRepository;
import swgohManager.repository.TerritoryBattleRepository;

@Service
@RequiredArgsConstructor
public class TbMembreService {

    private static final Instant DEBUT_SUIVI_MEMBRES = Instant.parse("2026-12-07T00:00:00Z");

    private final TerritoryBattleRepository territoryBattleRepository;
    private final TbMembreRepository tbMembreRepository;
    private final TbPlaneteReferenceRepository tbPlaneteReferenceRepository;
    private final JoueurRepository joueurRepository;

    public record MembreBilan(String nom, long dispo, long tentes, long vagues, long vaguesMax,
                              double vaguesTentees, long detTentes, long complets, long incomplets,
                              long zeros, List<Integer> evolution) {}

    public record PlaneteOption(String cle, String nom) {}

    public record Reponse(List<PlaneteOption> planetes, List<MembreBilan> membres) {}

    private record Planete(int phase, int conflict, boolean bonus) {
        String cle() { return phase + "-" + conflict + "-" + bonus; }
    }
    private record Slot(int round, Planete planete) {}
    private record Cle(Long tbId, String playerId, Slot slot) {}

    /** round et planete à null = tous. */
    public Reponse bilanMembres(int nb, Integer round, String planete) {
        List<TerritoryBattle> toutes = territoryBattleRepository.findAllByOrderByStartTimeDesc();
        if (toutes.isEmpty()) return new Reponse(List.of(), List.of());

        Set<Long> avecImport = new HashSet<>();
        Set<String> presents = new HashSet<>();
        Map<Long, Set<Slot>> ouvertes = new HashMap<>();
        Map<Cle, LigneProjection> imports = new HashMap<>();
        for (var p : tbMembreRepository.findImports(toutes.stream().map(TerritoryBattle::getId).toList())) {
            avecImport.add(p.getTbId());
            presents.add(p.getTbId() + "|" + p.getPlayerId());
            imports.put(new Cle(p.getTbId(), p.getPlayerId(), slot(p)), p);
            if (nz(p.getCombats()) > 0) {
                ouvertes.computeIfAbsent(p.getTbId(), k -> new HashSet<>()).add(slot(p));
            }
        }
        List<TerritoryBattle> tbs = new ArrayList<>(toutes.stream()
                .filter(t -> avecImport.contains(t.getId())).limit(nb).toList());
        if (tbs.isEmpty()) return new Reponse(List.of(), List.of());
        Collections.reverse(tbs);   // de la plus ancienne à la plus récente

        Map<Cle, LigneProjection> events = new HashMap<>();
        Set<String> roundsSuivis = new HashSet<>();
        for (var e : tbMembreRepository.findEvenements(tbs.stream().map(TerritoryBattle::getId).toList())) {
            events.put(new Cle(e.getTbId(), e.getPlayerId(), slot(e)), e);
            roundsSuivis.add(e.getTbId() + "|" + e.getRoundNum());
        }

        Map<Planete, TbPlaneteReference> refs = tbPlaneteReferenceRepository.findAll().stream()
                .collect(Collectors.toMap(
                        p -> new Planete(p.getPhase(), p.getConflict(), Boolean.TRUE.equals(p.getBonus())),
                        p -> p, (a, b) -> a));

        // Planètes proposées : celles ouvertes sur le round choisi, dans les BT retenues
        List<PlaneteOption> options = tbs.stream()
                .flatMap(t -> ouvertes.getOrDefault(t.getId(), Set.of()).stream())
                .filter(s -> round == null || s.round() == round)
                .map(Slot::planete)
                .distinct()
                .filter(refs::containsKey)
                .sorted(Comparator.comparingInt(Planete::phase).thenComparingInt(Planete::conflict)
                        .thenComparing(Planete::bonus))
                .map(p -> new PlaneteOption(p.cle(), "P" + p.phase() + " · " + refs.get(p).getPlaneteName()))
                .toList();

        List<MembreBilan> bilans = new ArrayList<>();
        for (Joueur j : joueurRepository.findAllByPresentInGuildTrue()) {
            long dispo = 0, tentes = 0, vagues = 0, vaguesMax = 0;
            long detTentes = 0, complets = 0, incomplets = 0, zeros = 0;
            double vaguesTentees = 0;
            List<Integer> evolution = new ArrayList<>();

            for (TerritoryBattle tb : tbs) {
                boolean present = presents.contains(tb.getId() + "|" + j.getPlayerId())
                        || (tb.getStartTime() != null && !tb.getStartTime().isBefore(DEBUT_SUIVI_MEMBRES)
                            && (j.getDateArrivee() == null || j.getDateArrivee().isBefore(tb.getStartTime())));
                if (!present) {
                    evolution.add(null);
                    continue;
                }
                long vTb = 0, maxTb = 0;
                for (Slot s : ouvertes.getOrDefault(tb.getId(), Set.of())) {
                    if (round != null && s.round() != round) continue;
                    if (planete != null && !planete.equals(s.planete().cle())) continue;
                    TbPlaneteReference ref = refs.get(s.planete());
                    if (ref == null) continue;
                    int cMax = nzI(ref.getToonStrikeClassic()) + nzI(ref.getToonStrikeSpecial()) + nzI(ref.getShipStrike());
                    if (cMax == 0) continue;
                    int vMax = nzI(ref.getVagues());
                    Cle cle = new Cle(tb.getId(), j.getPlayerId(), s);
                    LigneProjection i = imports.get(cle);
                    long a = i == null ? 0 : nz(i.getCombats());
                    long v = i == null ? 0 : nz(i.getVagues());

                    dispo += cMax;
                    tentes += a;
                    vTb += v;
                    maxTb += vMax;
                    vaguesTentees += a * (double) vMax / cMax;

                    // Détail fiable seulement si les événements retrouvent toutes les vagues de l'import
                    if (!roundsSuivis.contains(tb.getId() + "|" + s.round())) continue;
                    LigneProjection e = events.get(cle);
                    if ((e == null ? 0 : nz(e.getVagues())) != v) continue;
                    long avecVagues = e == null ? 0 : nz(e.getCombats());
                    long inc = e == null ? 0 : nz(e.getIncomplets());
                    detTentes += a;
                    incomplets += inc;
                    complets += avecVagues - inc;
                    zeros += Math.max(0, a - avecVagues);
                }
                vagues += vTb;
                vaguesMax += maxTb;
                evolution.add(maxTb == 0 ? null : (int) Math.round(100.0 * vTb / maxTb));
            }
            if (vaguesMax > 0) {
                bilans.add(new MembreBilan(j.getPlayerName(), dispo, tentes, vagues, vaguesMax,
                        vaguesTentees, detTentes, complets, incomplets, zeros, evolution));
            }
        }
        return new Reponse(options, bilans);
    }

    private Slot slot(LigneProjection p) {
        return new Slot(p.getRoundNum(), new Planete(p.getPhase(), p.getConflict(), Boolean.TRUE.equals(p.getBonus())));
    }

    private long nz(Long v) { return v != null ? v : 0L; }
    private int nzI(Integer v) { return v != null ? v : 0; }
}