package com.iahorizonplus.quizzboardbackend.dto.response;

/**
 * Cours de perfectionnement demandés ce mois-ci par l'apprenant.
 *
 * @param plus      abonnement Apprenant Plus en cours (sans lui, aucun cours ne peut être demandé)
 * @param used      cours demandés ce mois-ci
 * @param limit     cours autorisés par mois
 * @param remaining cours encore disponibles ce mois-ci
 */
public record RemedialQuotaResponse(boolean plus, int used, int limit, int remaining) {
}
