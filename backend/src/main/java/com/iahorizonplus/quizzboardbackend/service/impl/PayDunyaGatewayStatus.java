package com.iahorizonplus.quizzboardbackend.service.impl;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * Dernier refus des clés du serveur par PayDunya (« Private Key and Token combination is invalid »...).
 * Les clés peuvent sembler bien renseignées tout en étant refusées : l'état de santé de l'administration
 * le signale tant qu'une facture n'a pas été créée avec succès depuis.
 */
@Component
public class PayDunyaGatewayStatus {

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private volatile String lastRejection;
    private volatile LocalDateTime lastRejectionAt;

    public void keysRejected(String gatewayMessage) {
        lastRejection = gatewayMessage;
        lastRejectionAt = LocalDateTime.now();
    }

    public void invoiceCreated() {
        lastRejection = null;
        lastRejectionAt = null;
    }

    /** « PayDunya refuse les clés du serveur le 10/12/2026 14:05 : … », vide si aucun refus récent. */
    public Optional<String> lastRejectionSummary() {
        String message = lastRejection;
        LocalDateTime at = lastRejectionAt;
        if (message == null || at == null) return Optional.empty();
        return Optional.of("PayDunya refuse les clés du serveur (dernier refus le " + at.format(FORMAT) + ") : " + message
                + ". Vérifiez PAYDUNYA_MASTER_KEY, PAYDUNYA_PRIVATE_KEY, PAYDUNYA_TOKEN et PAYDUNYA_MODE.");
    }
}
