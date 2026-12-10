package com.iahorizonplus.quizzboardbackend.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Reprise de données déjà exécutée (une seule fois par base) : son identifiant et sa date. */
@Entity
@Table(name = "data_migrations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class DataMigration {

    @Id
    private String id;

    private LocalDateTime executedAt;
}
