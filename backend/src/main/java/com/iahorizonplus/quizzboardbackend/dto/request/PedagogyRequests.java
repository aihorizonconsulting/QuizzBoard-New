package com.iahorizonplus.quizzboardbackend.dto.request;

import java.util.List;

/** Corps des requêtes de gestion pédagogique : UE, matières et affectation des enseignants. */
public final class PedagogyRequests {

    private PedagogyRequests() {
    }

    /** UE d'une classe (champ null = inchangé lors d'une modification). */
    public record UnitForm(String code, String title, Integer credits, Double coefficient) {}

    /** Matière ; unitId permet de la déplacer dans une autre UE de la même classe. */
    public record SubjectForm(String title, Double coefficient, Integer hours, String unitId) {}

    /** Nouvel ordre d'affichage : identifiants dans l'ordre voulu. */
    public record Order(List<String> ids) {}

    /** Enseignant à affecter : un compte trouvé par la recherche (userId) ou une adresse email. */
    public record TeacherAssignment(String userId, String email) {}
}
