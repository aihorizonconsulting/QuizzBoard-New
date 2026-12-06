package com.iahorizonplus.quizzboardbackend.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * Unité d'enseignement (UE) d'une classe : Promotion → Classe → UE → Matières.
 * Gérée uniquement par le propriétaire de la classe.
 */
@Entity
@Table(name = "teaching_units", indexes = @Index(name = "idx_teaching_units_class", columnList = "classId"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TeachingUnit {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(nullable = false)
    private String classId;

    @Column(length = 30)
    private String code; // ex : "UE1"

    @Column(nullable = false, length = 150)
    private String title;

    private Integer credits;     // crédits ECTS
    private Double coefficient;
    private Integer position;    // ordre d'affichage dans la classe

    @CreationTimestamp
    private LocalDateTime createdAt;
}
