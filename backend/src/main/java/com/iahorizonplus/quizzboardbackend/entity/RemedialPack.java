package com.iahorizonplus.quizzboardbackend.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * Parcours de perfectionnement : un mini-cours et un quiz d'entraînement générés par l'IA.
 * <ul>
 *   <li>origine QUIZ : préparé après un quiz réussi à moins de 70 %, sur les notions manquées. Un seul
 *   parcours par apprenant et par quiz (un nouvel échec met à jour le score et les notions) ;</li>
 *   <li>origine THEME : demandé par l'apprenant sur un thème ou une notion à revoir (quota mensuel
 *   Apprenant Plus). Son quizId est un identifiant technique « theme-… » qui ne désigne aucun quiz.</li>
 * </ul>
 */
@Entity
@Table(name = "remedial_packs", indexes = {
        @Index(name = "idx_remedial_user", columnList = "userId"),
        @Index(name = "idx_remedial_user_quiz", columnList = "userId, quizId")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RemedialPack {

    public static final String PENDING = "PENDING";
    public static final String GENERATING = "GENERATING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";

    public static final String ORIGIN_QUIZ = "QUIZ";
    public static final String ORIGIN_THEME = "THEME";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false)
    private String userId;

    @Column(nullable = false)
    private String quizId;

    private String quizTitle;

    /** Dernière participation ratée à l'origine du parcours. */
    private String participationId;

    private double scorePercent;

    /** Questions manquées et leur bonne réponse (tableau JSON de textes). */
    @Column(columnDefinition = "TEXT")
    private String missedNotions;

    private int missedCount;

    @Builder.Default
    private String status = PENDING;

    /** Contenu généré : {"chapters": [...], "questions": [...]} (JSON). */
    @Column(columnDefinition = "TEXT")
    private String content;

    private String failureReason;

    /** Meilleur score obtenu au quiz d'entraînement (null tant qu'il n'a pas été fait). */
    private Double bestPracticeScore;

    private int practiceAttempts;

    /** Score du dernier quiz d'entraînement (null tant qu'il n'a pas été fait). */
    private Double lastPracticeScore;

    /** QUIZ ou THEME (null pour les parcours créés avant les cours à la demande : QUIZ). */
    private String origin;

    /** Numéros des chapitres lus par l'apprenant (tableau JSON d'entiers). */
    @Column(columnDefinition = "TEXT")
    private String readChapters;

    @CreationTimestamp
    private LocalDateTime createdAt;

    @UpdateTimestamp
    private LocalDateTime updatedAt;

    private LocalDateTime readyAt;

    public boolean isThemeCourse() {
        return ORIGIN_THEME.equals(origin);
    }
}
