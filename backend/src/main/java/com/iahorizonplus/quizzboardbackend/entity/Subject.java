package com.iahorizonplus.quizzboardbackend.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Matière d'une UE. Le propriétaire de la classe l'affecte à un ou plusieurs enseignants, reconnus par
 * leur email : un enseignant invité sans compte obtient l'accès dès qu'il s'inscrit avec cet email,
 * et un enseignant désaffecté perd l'accès immédiatement (droits vérifiés à chaque requête).
 */
@Entity
@Table(name = "subjects", indexes = {
        @Index(name = "idx_subjects_class", columnList = "classId"),
        @Index(name = "idx_subjects_unit", columnList = "unitId")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Subject {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false)
    private String unitId;

    @Column(nullable = false)
    private String classId;

    @Column(nullable = false, length = 150)
    private String title;

    private Double coefficient;
    private Integer hours;      // volume horaire
    private Integer position;   // ordre d'affichage dans l'UE

    /**
     * Matière par défaut de la classe (dans l'« UE par défaut ») : elle reçoit les quiz assignés à la classe
     * sans choix de matière, dont les quiz assignés avant la gestion pédagogique. Renommable comme les autres.
     */
    private Boolean defaultSubject;

    /** Emails (en minuscules) des enseignants affectés. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "subject_teachers", joinColumns = @JoinColumn(name = "subject_id"))
    @Column(name = "teacher_email")
    @Builder.Default
    private Set<String> teacherEmails = new LinkedHashSet<>();

    /** Quiz rattachés à la matière (ils sont aussi assignés à la classe). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "subject_quizzes", joinColumns = @JoinColumn(name = "subject_id"))
    @Column(name = "quiz_id")
    @Builder.Default
    private Set<String> quizIds = new LinkedHashSet<>();

    /** Cours rattachés à la matière (ils sont aussi assignés à la classe). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "subject_courses", joinColumns = @JoinColumn(name = "subject_id"))
    @Column(name = "course_id")
    @Builder.Default
    private Set<String> courseIds = new LinkedHashSet<>();

    @CreationTimestamp
    private LocalDateTime createdAt;
}
