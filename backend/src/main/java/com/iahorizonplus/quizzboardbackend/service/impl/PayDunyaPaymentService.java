package com.iahorizonplus.quizzboardbackend.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iahorizonplus.quizzboardbackend.config.PayDunyaConfig;
import com.iahorizonplus.quizzboardbackend.dto.response.PaymentInitiateResponse;
import com.iahorizonplus.quizzboardbackend.entity.*;
import com.iahorizonplus.quizzboardbackend.exception.BadRequestException;
import com.iahorizonplus.quizzboardbackend.exception.ResourceNotFoundException;
import com.iahorizonplus.quizzboardbackend.external.SmtpEmailService;
import com.iahorizonplus.quizzboardbackend.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class PayDunyaPaymentService {

    private final PayDunyaConfig payDunyaConfig;
    private final TransactionRepository transactionRepository;
    private final PaymentSettlementService paymentSettlementService;
    private final SmtpEmailService emailService;
    private final PayDunyaGatewayStatus gatewayStatus;
    private final ObjectMapper objectMapper = new ObjectMapper();

    // Paiement simulé : uniquement sur un environnement de test sans clés PayDunya (jamais en production)
    @Value("${app.payment.simulation-enabled:false}")
    private boolean simulationEnabled;

    @Value("${app.url:http://localhost:4200}")
    private String appBaseUrl;

    static final String SIMULATION_TOKEN_PREFIX = "SIM-";
    /** Problème de configuration du serveur : l'utilisateur n'y peut rien, le détail est dans les journaux. */
    static final String UNAVAILABLE_MESSAGE = "Le paiement PayDunya est momentanément indisponible : aucun montant n'a été débité. "
            + "Réessayez un peu plus tard ou contactez le support QuizzBoard.";
    private final RestTemplate restTemplate = new RestTemplate();

    /**
     * Initialise une facture et session de paiement PayDunya
     */
    @Transactional
    public PaymentInitiateResponse createCheckout(String reference, Double amountFcfa, String userEmail) {
        log.info("Initialisation du paiement PayDunya pour {} (Ref: {}, Montant: {} FCFA)", userEmail, reference, amountFcfa);

        TransactionRecord transaction = transactionRepository.findByReference(reference)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction introuvable avec la référence : " + reference));

        if (simulationEnabled && !payDunyaConfig.isConfigured()) {
            String simulatedToken = SIMULATION_TOKEN_PREFIX + reference;
            transaction.setPaydunyaToken(simulatedToken);
            transaction.setStatus(PaymentStatus.PENDING);
            transactionRepository.save(transaction);
            String base = appBaseUrl.endsWith("/") ? appBaseUrl.substring(0, appBaseUrl.length() - 1) : appBaseUrl;
            String checkoutUrl = base + "/app/subscription/callback?token=" + simulatedToken + "&simulation=1";
            log.warn("Paiement SIMULÉ (environnement de test) pour {} : référence {}", userEmail, reference);
            return new PaymentInitiateResponse(simulatedToken, reference, PaymentMethod.PAYDUNYA, amountFcfa, "FCFA",
                    checkoutUrl, null, true, "Paiement simulé (environnement de test) : aucun débit réel.");
        }

        if (!payDunyaConfig.isConfigured()) {
            transaction.setStatus(PaymentStatus.FAILED);
            transactionRepository.save(transaction);
            log.error("Paiement PayDunya impossible : clés PayDunya absentes ou factices sur le serveur (PAYDUNYA_MASTER_KEY / PAYDUNYA_PRIVATE_KEY / PAYDUNYA_TOKEN).");
            throw new BadRequestException("paydunya", UNAVAILABLE_MESSAGE);
        }

        try {
            // Création de la facture PayDunya via API REST
            String url = payDunyaConfig.getBaseUrl() + "/checkout-invoice/create";

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("PAYDUNYA-MASTER-KEY", payDunyaConfig.getMasterKey());
            headers.set("PAYDUNYA-PRIVATE-KEY", payDunyaConfig.getPrivateKey());
            headers.set("PAYDUNYA-TOKEN", payDunyaConfig.getToken());

            // Libellé affiché par PayDunya (page de paiement et reçu) : celui du forfait réellement payé
            Map<String, Object> invoice = Map.of(
                    "total_amount", amountFcfa.intValue(),
                    "description", checkoutDescription(transaction.getPlan())
            );

            Map<String, Object> store = Map.of(
                    "name", "QuizzBoard",
                    "tagline", "Plateforme IA de Quiz & Évaluations Interactives",
                    "website_url", "https://quizzboard.com"
            );

            Map<String, Object> actions = Map.of(
                    "cancel_url", payDunyaConfig.getCancelUrl(),
                    "return_url", payDunyaConfig.getReturnUrl(),
                    "callback_url", payDunyaConfig.getCallbackUrl()
            );

            Map<String, Object> customData = Map.of(
                    "reference", reference,
                    "user_email", userEmail
            );

            Map<String, Object> body = Map.of(
                    "invoice", invoice,
                    "store", store,
                    "actions", actions,
                    "custom_data", customData
            );

            HttpEntity<Map<String, Object>> requestEntity = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, requestEntity, String.class);

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode root = objectMapper.readTree(response.getBody());
                String responseCode = root.path("response_code").asText();

                if ("00".equals(responseCode)) {
                    String checkoutUrl = root.path("response_text").asText();
                    String invoiceToken = root.path("token").asText();

                    transaction.setPaydunyaToken(invoiceToken);
                    transactionRepository.save(transaction);
                    gatewayStatus.invoiceCreated();

                    log.info("Facture PayDunya créée avec succès : token={}, checkoutUrl={}", invoiceToken, checkoutUrl);
                    return new PaymentInitiateResponse(
                            invoiceToken,
                            reference,
                            PaymentMethod.PAYDUNYA,
                            amountFcfa,
                            "FCFA",
                            checkoutUrl,
                            "https://api.qrserver.com/v1/create-qr-code/?size=250x250&data=" + checkoutUrl,
                            false,
                            "Facture PayDunya générée avec succès."
                    );
                } else {
                    log.error("PayDunya a retourné une erreur : {}", response.getBody());
                    transaction.setStatus(PaymentStatus.FAILED);
                    transactionRepository.save(transaction);
                    throw new BadRequestException("paydunya", resolveGatewayErrorMessage(root));
                }
            }
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            log.error("Erreur lors de l'appel à l'API PayDunya : {}", e.getMessage(), e);
        }

        transaction.setStatus(PaymentStatus.FAILED);
        transactionRepository.save(transaction);
        throw new BadRequestException("paydunya", "PayDunya n'a pas pu créer la facture. Aucun paiement simulé n'est autorisé sur cet environnement.");
    }

    static String checkoutDescription(String plan) {
        boolean learnerPlan = "LEARNER_PLUS".equalsIgnoreCase(plan) || "LEARNER_MONTHLY".equalsIgnoreCase(plan);
        return learnerPlan
                ? "Abonnement QuizzBoard Apprenant Plus (mensuel)"
                : "Abonnement QuizzBoard STARTER (mensuel)";
    }

    /**
     * Message montré à l'utilisateur. Un refus des clés du serveur (« Private Key and Token combination is
     * invalid », Master Key invalide...) n'est pas de son fait : on lui dit que le paiement est momentanément
     * indisponible, le détail technique reste dans les journaux du serveur pour l'administrateur.
     */
    private String resolveGatewayErrorMessage(JsonNode root) {
        String gatewayMessage = root.path("response_text").asText("");
        String lower = gatewayMessage.toLowerCase();
        if (lower.contains("key") || lower.contains("token") || lower.contains("api")) {
            log.error("PayDunya refuse les clés du serveur (PAYDUNYA_MASTER_KEY / PAYDUNYA_PRIVATE_KEY / PAYDUNYA_TOKEN / PAYDUNYA_MODE) : {}", gatewayMessage);
            gatewayStatus.keysRejected(gatewayMessage);
            return UNAVAILABLE_MESSAGE;
        }
        if (!gatewayMessage.isBlank()) {
            return "PayDunya refuse la transaction : " + gatewayMessage;
        }
        return "PayDunya n'a pas pu créer la facture : aucun montant n'a été débité. Réessayez un peu plus tard.";
    }

    /**
     * Vérifie et confirme le paiement auprès de PayDunya (Server-to-Server)
     */
    @Transactional
    public Invoice confirmInvoice(String token) {
        log.info("Confirmation de paiement PayDunya demandée pour le token : {}", token);

        if (token == null || token.isBlank()) {
            throw new BadRequestException("token", "Le token PayDunya est manquant.");
        }

        if (token.startsWith("mock-")) {
            throw new BadRequestException("token", "Les tokens de paiement simulé ne sont pas acceptés sur cet environnement.");
        }

        if (token.startsWith(SIMULATION_TOKEN_PREFIX)) {
            if (!simulationEnabled) {
                throw new BadRequestException("token", "Les paiements simulés sont désactivés sur cet environnement.");
            }
            TransactionRecord simulated = transactionRepository.findByPaydunyaToken(token)
                    .orElseThrow(() -> new ResourceNotFoundException("Aucune transaction simulée pour ce token."));
            return paymentSettlementService.settleSuccessfulPayment(simulated.getReference());
        }

        TransactionRecord transaction = transactionRepository.findByPaydunyaToken(token)
                .orElse(null);

        // Si PayDunya est configuré, on appelle l'API officielle pour confirmation
        if (payDunyaConfig.isConfigured()) {
            try {
                String confirmUrl = payDunyaConfig.getBaseUrl() + "/checkout-invoice/confirm/" + token;

                HttpHeaders headers = new HttpHeaders();
                headers.set("PAYDUNYA-MASTER-KEY", payDunyaConfig.getMasterKey());
                headers.set("PAYDUNYA-PRIVATE-KEY", payDunyaConfig.getPrivateKey());
                headers.set("PAYDUNYA-TOKEN", payDunyaConfig.getToken());

                HttpEntity<Void> entity = new HttpEntity<>(headers);
                ResponseEntity<String> response = restTemplate.exchange(confirmUrl, HttpMethod.GET, entity, String.class);

                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    JsonNode root = objectMapper.readTree(response.getBody());
                    String status = root.path("status").asText();
                    log.info("Statut PayDunya reçu pour token {} : {}", token, status);

                    String reference = root.path("custom_data").path("reference").asText();
                    if ((reference == null || reference.isBlank()) && transaction != null) {
                        reference = transaction.getReference();
                    }

                    if ("completed".equalsIgnoreCase(status)) {
                        if (reference != null && !reference.isBlank()) {
                            return paymentSettlementService.settleSuccessfulPayment(reference);
                        }
                    } else if ("cancelled".equalsIgnoreCase(status)) {
                        if (transaction != null) {
                            transaction.setStatus(PaymentStatus.CANCELLED);
                            transactionRepository.save(transaction);
                        }
                        throw new BadRequestException("status", "Le paiement a été annulé par l'utilisateur.");
                    } else {
                        log.info("Paiement en attente de validation (statut: {})", status);
                        if (transaction != null) {
                            transaction.setStatus(PaymentStatus.PENDING);
                            transactionRepository.save(transaction);
                        }
                        return null;
                    }
                }
            } catch (BadRequestException bre) {
                throw bre;
            } catch (Exception e) {
                log.error("Erreur lors de la vérification du paiement PayDunya : {}", e.getMessage(), e);
            }
        }

        throw new ResourceNotFoundException("Aucune transaction trouvée pour le token PayDunya : " + token);
    }

    /**
     * Traitement du webhook IPN de PayDunya
     */
    @Transactional
    public boolean handleIpn(Map<String, Object> payload) {
        log.info("Réception d'un webhook IPN PayDunya : {}", payload);

        try {
            // Vérification du hash si PayDunya est configuré
            if (payDunyaConfig.isConfigured() && payload.containsKey("data")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> data = (Map<String, Object>) payload.get("data");
                String receivedHash = (String) data.get("hash");

                if (receivedHash != null) {
                    MessageDigest md = MessageDigest.getInstance("SHA-512");
                    byte[] digest = md.digest(payDunyaConfig.getMasterKey().getBytes(StandardCharsets.UTF_8));
                    String calculatedHash = HexFormat.of().formatHex(digest);

                    if (!calculatedHash.equalsIgnoreCase(receivedHash)) {
                        log.warn("Hash IPN PayDunya invalide ! Calculé: {}, Reçu: {}", calculatedHash, receivedHash);
                        return false;
                    }
                }

                String status = (String) data.get("status");
                @SuppressWarnings("unchecked")
                Map<String, Object> customData = (Map<String, Object>) data.get("custom_data");
                String reference = customData != null ? (String) customData.get("reference") : null;

                if ("completed".equalsIgnoreCase(status) && reference != null) {
                    log.info("IPN PayDunya valide et succès confirmé pour la référence {}", reference);
                    paymentSettlementService.settleSuccessfulPayment(reference);
                    return true;
                }
            }
        } catch (Exception e) {
            log.error("Erreur lors du traitement de l'IPN PayDunya : {}", e.getMessage(), e);
        }
        return false;
    }
}
