package swgohManager.repository;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import swgohManager.model.TbEvent;

/** Requêtes de l'onglet Membres de l'analyse BT. */
public interface TbMembreRepository extends Repository<TbEvent, Long> {

    interface LigneProjection {
        Long getTbId();
        String getPlayerId();
        Integer getRoundNum();
        Integer getPhase();
        Integer getConflict();
        Boolean getBonus();
        Long getCombats();      // import : tentés ; événements : combats avec au moins 1 vague
        Long getVagues();
        Long getIncomplets();   // 0 pour l'import
    }

    @Query(value = """
            SELECT a.territory_battle_id AS "tbId", s.player_id AS "playerId", a.round_num AS "roundNum",
                   a.phase AS "phase", a.conflict AS "conflict", a.bonus AS "bonus",
                   CAST(SUM(CASE WHEN a.stat_type ILIKE '%strike_attempt%' THEN s.score ELSE 0 END) AS bigint) AS "combats",
                   CAST(SUM(CASE WHEN a.stat_type ILIKE '%strike_encounter%' THEN s.score ELSE 0 END) AS bigint) AS "vagues",
                   CAST(0 AS bigint) AS "incomplets"
            FROM tb_import_score_joueur s
            JOIN tb_import_activite a ON a.id = s.tb_import_activite_id
            WHERE a.territory_battle_id IN (:tbIds) AND a.phase IS NOT NULL
            GROUP BY 1, 2, 3, 4, 5, 6
            """, nativeQuery = true)
    List<LigneProjection> findImports(@Param("tbIds") List<Long> tbIds);

    @Query(value = """
            SELECT x.tb_id AS "tbId", x.author_id AS "playerId", x.rnd AS "roundNum",
                   x.phase AS "phase", x.conflict AS "conflict", x.bonus AS "bonus",
                   COUNT(*) FILTER (WHERE x.faites > 0) AS "combats",
                   CAST(SUM(x.faites) AS bigint) AS "vagues",
                   COUNT(*) FILTER (WHERE x.faites > 0 AND x.faites < x.total) AS "incomplets"
            FROM (
                SELECT tb.id AS tb_id, e.author_id, e.source_zone_id,
                       CAST(FLOOR(EXTRACT(EPOCH FROM (e.event_time - tb.start_time)) / 86400) AS integer) + 1 AS rnd,
                       e.phase, e.conflict, e.bonus,
                       MAX(COALESCE(e.mission_faites, 0)) AS faites,
                       MAX(COALESCE(e.mission_total, 0)) AS total
                FROM tb_event e
                JOIN territory_battle tb ON tb.instance_id = e.instance_id
                WHERE tb.id IN (:tbIds) AND e.author_id IS NOT NULL AND e.phase IS NOT NULL
                  AND e.type IN ('STRIKE_COMPLETE', 'STRIKE_PARTIAL')
                GROUP BY 1, 2, 3, 4, 5, 6, 7
            ) x
            GROUP BY 1, 2, 3, 4, 5, 6
            """, nativeQuery = true)
    List<LigneProjection> findEvenements(@Param("tbIds") List<Long> tbIds);
}