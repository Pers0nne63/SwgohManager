package swgohManager.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

@Entity
@Table(name = "joueurs",
		indexes = {
        // 1. Index simple sur une colonne
        @Index(name = "idx_playerId", columnList = "playerId")
		}
)
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class Joueur {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String playerId;
    private String playerName;
    private String GuildId;
    private String GuildName;
    private Long galacticPower;
    private String leagueId;
    private Long shipGalacticPower;
    private Long characterGalacticPower;

    @Builder.Default
    private boolean presentInGuild = true;
	/** Arrivée dans la guilde constatée par la synchro. Null = déjà présent avant le suivi. */
    private Instant dateArrivee;
    /** Départ constaté par la synchro. Null = toujours présent, ou parti avant le suivi. */
    private Instant dateDepart;

    @UpdateTimestamp
    private Instant dateMiseAJour;
}