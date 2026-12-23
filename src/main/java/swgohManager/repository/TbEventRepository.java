package swgohManager.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import swgohManager.model.TbEvent;

public interface TbEventRepository extends JpaRepository<TbEvent, Long> {

    /** Trou entre deux événements consécutifs (avec points) d'une même zone. */
    interface TrouProjection {
        String getEventId();          // événement situé APRÈS le trou
        String getZoneId();
        Long getDebutMs();            // timestamp (ms) de l'événement précédent connu
        Long getFinMs();              // timestamp (ms) de l'événement suivant connu
        Long getPointsManquants();
    }

    /** Nombre d'événements par tranche de 30 min (depuis :debut) et par type, pour l'analyse. */
    interface RepartitionProjection {
        Integer getSlot();   // numéro de la tranche de 30 min depuis le début (0 = première tranche)
        String getType();
        Long getNb();
    }

    /** Nombre d'événements par tranche de 30 min et par zone (sert à simuler la fréquence d'appel). */
    interface RepartitionZoneProjection {
        Integer getSlot();
        String getZoneId();
        Long getNb();
    }

    /** Premier événement avec points connu d'une zone : si pointsAvant > 0, le début de la zone n'a jamais été reçu. */
    interface DebutZoneProjection {
        String getZoneId();
        Long getDebutMs();
        Long getPointsAvant();
    }
    
    /** Date du dernier événement en base (vide si la table l'est). */
    @Query("SELECT MAX(e.eventTime) FROM TbEvent e")
    Optional<Instant> findDernierEventTime();

    /** Ids d'événements déjà en base pour une TB : sert à n'insérer que les nouveaux. */
    @Query("SELECT e.eventId FROM TbEvent e WHERE e.instanceId = :instanceId")
    Set<String> findEventIdsByInstanceId(@Param("instanceId") String instanceId);
    
    /** Supprime les événements de toutes les BT sauf les :nb plus récentes (selon leur dernier événement). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM tb_event
            WHERE instance_id NOT IN (
                SELECT instance_id FROM tb_event
                GROUP BY instance_id
                ORDER BY MAX(event_time) DESC
                LIMIT :nb
            )
            """, nativeQuery = true)
    int purgerSauf(@Param("nb") int nb);
    
    interface CombatStatProjection {
        String getSourceZoneId();
        Long getNbComplete();
        Long getNbPartiel();
        Long getJoueurs();
        Long getPoints();
        Long getDernierMs();
    }

    /** Bilan par zone source (combat, mission spéciale, peloton) d'une BT. */
    @Query(value = """
            SELECT e.source_zone_id AS "sourceZoneId",
                   COUNT(*) FILTER (WHERE e.type IN ('STRIKE_COMPLETE','COVERT','PLATOON_COMPLETED','PLANET_PLATOON_COMPLETED')) AS "nbComplete",
                   COUNT(*) FILTER (WHERE e.type = 'STRIKE_PARTIAL') AS "nbPartiel",
                   COUNT(DISTINCT e.author_id) AS "joueurs",
                   CAST(COALESCE(SUM(e.score_delta), 0) AS bigint) AS "points",
                   CAST(EXTRACT(EPOCH FROM MAX(e.event_time)) * 1000 AS bigint) AS "dernierMs"
            FROM tb_event e
            WHERE e.instance_id = :instanceId
              AND e.source_zone_id IS NOT NULL
              AND e.type IN ('STRIKE_COMPLETE','STRIKE_PARTIAL','COVERT','PLATOON_COMPLETED','PLANET_PLATOON_COMPLETED')
            GROUP BY e.source_zone_id
            """, nativeQuery = true)
    List<CombatStatProjection> findBilanParSourceZone(@Param("instanceId") String instanceId);

    /**
     * Trous de la TB : pour chaque zone, les événements portant des points (score_total > 0) sont chaînés par date ;
     * le score cumulé doit augmenter exactement de score_delta d'un événement au suivant, sinon la différence
     * correspond aux points d'événements jamais reçus (hors de la fenêtre de 50 événements de l'API).
     * Ne détecte pas les covert / étoiles manquants (pas de points). Le 1er événement connu d'une zone n'a pas de précédent.
     */
    @Query(value = """
            SELECT t."eventId" AS "eventId", t."zoneId" AS "zoneId", t."debutMs" AS "debutMs",
                   t."finMs" AS "finMs", t."pointsManquants" AS "pointsManquants"
            FROM (
                SELECT e.event_id AS "eventId",
                       e.zone_id AS "zoneId",
                       CAST(EXTRACT(EPOCH FROM LAG(e.event_time) OVER w) * 1000 AS bigint) AS "debutMs",
                       CAST(EXTRACT(EPOCH FROM e.event_time) * 1000 AS bigint) AS "finMs",
                       e.score_total - LAG(e.score_total) OVER w - e.score_delta AS "pointsManquants"
                FROM tb_event e
                WHERE e.instance_id = :instanceId AND e.score_total > 0
                WINDOW w AS (PARTITION BY e.zone_id ORDER BY e.event_time, e.id)
            ) t
            WHERE t."pointsManquants" IS NOT NULL AND t."pointsManquants" <> 0
            ORDER BY t."zoneId", t."finMs"
            """, nativeQuery = true)
    List<TrouProjection> findTrousByInstanceId(@Param("instanceId") String instanceId);

    /**
     * Répartition des événements d'une TB par tranche de 30 min depuis :debut et par type (:fin exclue).
     * Les tranches sans événement ne sont pas renvoyées (à compléter par des 0 côté affichage).
     */
    @Query(value = """
            SELECT CAST(FLOOR(EXTRACT(EPOCH FROM (e.event_time - CAST(:debut AS timestamp with time zone))) / 1800) AS integer) AS "slot",
                   e.type AS "type",
                   COUNT(*) AS "nb"
            FROM tb_event e
            WHERE e.instance_id = :instanceId
              AND e.event_time >= CAST(:debut AS timestamp with time zone)
              AND e.event_time < CAST(:fin AS timestamp with time zone)
            GROUP BY 1, 2
            ORDER BY 1, 2
            """, nativeQuery = true)
    List<RepartitionProjection> repartitionParTrancheEtType(@Param("instanceId") String instanceId,
                                                           @Param("debut") Instant debut,
                                                           @Param("fin") Instant fin);

    /** Répartition des événements d'une TB par tranche de 30 min depuis :debut et par zone (:fin exclue). */
    @Query(value = """
            SELECT CAST(FLOOR(EXTRACT(EPOCH FROM (e.event_time - CAST(:debut AS timestamp with time zone))) / 1800) AS integer) AS "slot",
                   e.zone_id AS "zoneId",
                   COUNT(*) AS "nb"
            FROM tb_event e
            WHERE e.instance_id = :instanceId
              AND e.event_time >= CAST(:debut AS timestamp with time zone)
              AND e.event_time < CAST(:fin AS timestamp with time zone)
            GROUP BY 1, 2
            ORDER BY 1, 2
            """, nativeQuery = true)
    List<RepartitionZoneProjection> repartitionParTrancheEtZone(@Param("instanceId") String instanceId,
                                                               @Param("debut") Instant debut,
                                                               @Param("fin") Instant fin);

    /** Pour chaque zone, son premier événement portant des points et les points déjà acquis avant lui. */
    @Query(value = """
            SELECT DISTINCT ON (e.zone_id)
                   e.zone_id AS "zoneId",
                   CAST(EXTRACT(EPOCH FROM e.event_time) * 1000 AS bigint) AS "debutMs",
                   e.score_total - e.score_delta AS "pointsAvant"
            FROM tb_event e
            WHERE e.instance_id = :instanceId AND e.score_total > 0
            ORDER BY e.zone_id, e.event_time, e.id
            """, nativeQuery = true)
    List<DebutZoneProjection> findDebutsConnusByInstanceId(@Param("instanceId") String instanceId);
    
    /** Participation d'un joueur à une zone source (combat, covert, peloton) sur une période. */
    interface ParticipationProjection {
        String getSourceZoneId();
        String getAuthorId();
        Boolean getReussi();    // au moins un événement terminé (strike complet, covert, peloton)
        Boolean getPartiel();   // au moins un strike partiel
    }

    /** Membre de la guilde (table joueurs). */
    interface MembreProjection {
        String getPlayerId();
        String getPlayerName();
    }
    
    /** Planètes (zone_id) ayant au moins un événement sur la période [:debut, :fin[. */
    @Query(value = """
            SELECT DISTINCT e.zone_id
            FROM tb_event e
            WHERE e.instance_id = :instanceId
              AND e.zone_id IS NOT NULL
              AND e.event_time >= CAST(:debut AS timestamp with time zone)
              AND e.event_time < CAST(:fin AS timestamp with time zone)
            """, nativeQuery = true)
    List<String> findZonesActivesSurPeriode(@Param("instanceId") String instanceId,
                                            @Param("debut") Instant debut,
                                            @Param("fin") Instant fin);

    /** Qui a fait quoi sur chaque zone source pendant la période [:debut, :fin[. */
    @Query(value = """
            SELECT e.source_zone_id AS "sourceZoneId",
                   e.author_id AS "authorId",
                   BOOL_OR(e.type IN ('STRIKE_COMPLETE','COVERT','PLATOON_COMPLETED','PLANET_PLATOON_COMPLETED')) AS "reussi",
                   BOOL_OR(e.type = 'STRIKE_PARTIAL') AS "partiel"
            FROM tb_event e
            WHERE e.instance_id = :instanceId
              AND e.source_zone_id IS NOT NULL
              AND e.author_id IS NOT NULL
              AND e.type IN ('STRIKE_COMPLETE','STRIKE_PARTIAL','COVERT','PLATOON_COMPLETED','PLANET_PLATOON_COMPLETED')
              AND e.event_time >= CAST(:debut AS timestamp with time zone)
              AND e.event_time < CAST(:fin AS timestamp with time zone)
            GROUP BY e.source_zone_id, e.author_id
            """, nativeQuery = true)
    List<ParticipationProjection> findParticipationsSurPeriode(@Param("instanceId") String instanceId,
                                                               @Param("debut") Instant debut,
                                                               @Param("fin") Instant fin);

    /**
     * Membres présents sur le round [:debut, :fin[ :
     * - joueur ayant des événements dans la TB : compté à partir de son 1er événement ; s'il a quitté
     *   la guilde depuis, compté seulement jusqu'au round de son dernier événement ;
     * - TB en cours : on ajoute les membres actuels qui n'ont encore aucun événement.
     */
    @Query(value = """
            WITH guilde AS (
                SELECT e.guild_id FROM tb_event e
                WHERE e.instance_id = :instanceId AND e.guild_id IS NOT NULL
                LIMIT 1
            ),
            activite AS (
                SELECT e.author_id AS player_id,
                       MAX(e.author_name) AS author_name,
                       MIN(e.event_time) AS premier,
                       MAX(e.event_time) AS dernier
                FROM tb_event e
                WHERE e.instance_id = :instanceId AND e.author_id IS NOT NULL
                GROUP BY e.author_id
            ),
            actuels AS (
                SELECT j.player_id
                FROM joueurs j
                WHERE j.present_in_guild = true
                  AND j.guild_id = (SELECT guild_id FROM guilde)
            ),
            ids AS (
                SELECT a.player_id
                FROM activite a
                WHERE a.premier < CAST(:fin AS timestamp with time zone)
                  AND (a.dernier >= CAST(:debut AS timestamp with time zone)
                       OR (NOT CAST(:suivi AS boolean)
                           AND a.player_id IN (SELECT player_id FROM actuels)))
                UNION
                SELECT j.player_id
                FROM joueurs j
                WHERE CAST(:suivi AS boolean)
                  AND (j.date_arrivee IS NULL OR j.date_arrivee < CAST(:fin AS timestamp with time zone))
                  AND (j.player_id IN (SELECT player_id FROM actuels)
                       OR j.date_depart >= CAST(:debut AS timestamp with time zone))
            )
            SELECT ids.player_id AS "playerId",
                   COALESCE(j.player_name, a.author_name, ids.player_id) AS "playerName"
            FROM ids
            LEFT JOIN joueurs j ON j.player_id = ids.player_id
            LEFT JOIN activite a ON a.player_id = ids.player_id
            ORDER BY LOWER(COALESCE(j.player_name, a.author_name, ids.player_id))
            """, nativeQuery = true)
    List<MembreProjection> findMembresGuilde(@Param("instanceId") String instanceId,
                                             @Param("debut") Instant debut,
                                             @Param("fin") Instant fin,
                                             @Param("suivi") boolean suivi);
    
}