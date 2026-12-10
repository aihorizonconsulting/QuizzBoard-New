package com.iahorizonplus.quizzboardbackend.service;

import com.iahorizonplus.quizzboardbackend.config.PayDunyaConfig;
import com.iahorizonplus.quizzboardbackend.entity.PaymentStatus;
import com.iahorizonplus.quizzboardbackend.entity.TransactionRecord;
import com.iahorizonplus.quizzboardbackend.exception.BadRequestException;
import com.iahorizonplus.quizzboardbackend.external.SmtpEmailService;
import com.iahorizonplus.quizzboardbackend.repository.TransactionRepository;
import com.iahorizonplus.quizzboardbackend.service.impl.PayDunyaGatewayStatus;
import com.iahorizonplus.quizzboardbackend.service.impl.PayDunyaPaymentService;
import com.iahorizonplus.quizzboardbackend.service.impl.PaymentSettlementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PayDunyaPaymentServiceTest {

    @Mock
    private PayDunyaConfig payDunyaConfig;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private PaymentSettlementService paymentSettlementService;

    @Mock
    private SmtpEmailService emailService;

    @Spy
    private PayDunyaGatewayStatus gatewayStatus = new PayDunyaGatewayStatus();

    @InjectMocks
    private PayDunyaPaymentService payDunyaPaymentService;

    private TransactionRecord transaction;

    @BeforeEach
    void setUp() {
        transaction = TransactionRecord.builder()
                .id("tx-1")
                .reference("PD-12345")
                .amountFcfa(9900.0)
                .userEmail("client@quizzboard.com")
                .status(PaymentStatus.INITIATED)
                .build();
    }

    @Test
    @DisplayName("Initiation PayDunya réelle : rejet si clés manquantes")
    void createCheckout_MissingConfig_ThrowsBadRequestException() {
        when(transactionRepository.findByReference("PD-12345")).thenReturn(Optional.of(transaction));
        when(payDunyaConfig.isConfigured()).thenReturn(false);

        assertThatThrownBy(() -> payDunyaPaymentService.createCheckout("PD-12345", 9900.0, "client@quizzboard.com"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("PayDunya est momentanément indisponible");

        assertThat(transaction.getStatus()).isEqualTo(PaymentStatus.FAILED);
        verify(transactionRepository).save(transaction);
    }

    @Test
    @DisplayName("Clés refusées par PayDunya : message compréhensible, libellé du forfait payé, alerte pour l'administration")
    @SuppressWarnings("unchecked")
    void createCheckout_KeysRejected_FriendlyMessageAndHealthAlert() {
        transaction.setPlan("LEARNER_PLUS");
        when(transactionRepository.findByReference("PD-12345")).thenReturn(Optional.of(transaction));
        when(payDunyaConfig.isConfigured()).thenReturn(true);
        when(payDunyaConfig.getBaseUrl()).thenReturn("https://app.paydunya.com/api/v1");
        when(payDunyaConfig.getCancelUrl()).thenReturn("https://quizzboard.com/app/subscription/callback?status=cancelled");
        when(payDunyaConfig.getReturnUrl()).thenReturn("https://quizzboard.com/app/subscription/callback");
        when(payDunyaConfig.getCallbackUrl()).thenReturn("https://quizzboard.com/api/v1/payments/paydunya/ipn");
        RestTemplate restTemplate = mock(RestTemplate.class);
        ReflectionTestUtils.setField(payDunyaPaymentService, "restTemplate", restTemplate);
        ArgumentCaptor<HttpEntity<Map<String, Object>>> request = ArgumentCaptor.forClass(HttpEntity.class);
        when(restTemplate.postForEntity(anyString(), request.capture(), eq(String.class))).thenReturn(ResponseEntity.ok(
                "{\"response_code\":\"1001\",\"response_text\":\"LIVE Private Key and Token combination is invalid\"}"));

        assertThatThrownBy(() -> payDunyaPaymentService.createCheckout("PD-12345", 200.0, "client@quizzboard.com"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("momentanément indisponible")
                .hasMessageNotContaining("Private Key");

        Map<String, Object> invoice = (Map<String, Object>) request.getValue().getBody().get("invoice");
        assertThat(invoice.get("description")).isEqualTo("Abonnement QuizzBoard Apprenant Plus (mensuel)");
        assertThat(transaction.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(gatewayStatus.lastRejectionSummary()).hasValueSatisfying(summary ->
                assertThat(summary).contains("LIVE Private Key and Token combination is invalid", "PAYDUNYA_PRIVATE_KEY"));
    }

    @Test
    @DisplayName("Confirmation PayDunya réelle : rejet des tokens mock")
    void confirmInvoice_MockToken_ThrowsBadRequestException() {
        assertThatThrownBy(() -> payDunyaPaymentService.confirmInvoice("mock-PD-12345"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("simulé");

        verify(paymentSettlementService, never()).settleSuccessfulPayment(any());
    }

    @Test
    @DisplayName("Confirmation PayDunya : Rejet avec exception si token vide ou nul")
    void confirmInvoice_EmptyToken_ThrowsBadRequestException() {
        assertThatThrownBy(() -> payDunyaPaymentService.confirmInvoice(""))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("token");

        assertThatThrownBy(() -> payDunyaPaymentService.confirmInvoice(null))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("token");
    }

    @Test
    @DisplayName("Webhook IPN PayDunya : Validation rigoureuse de l'empreinte SHA-512 de la clé Master")
    void handleIpn_ValidSha512Hash_Success() throws Exception {
        String masterKey = "secure-master-key-xyz";
        when(payDunyaConfig.isConfigured()).thenReturn(true);
        when(payDunyaConfig.getMasterKey()).thenReturn(masterKey);

        MessageDigest md = MessageDigest.getInstance("SHA-512");
        String expectedHash = HexFormat.of().formatHex(md.digest(masterKey.getBytes(StandardCharsets.UTF_8)));

        Map<String, Object> data = Map.of(
                "hash", expectedHash,
                "status", "completed",
                "custom_data", Map.of("reference", "PD-12345")
        );
        Map<String, Object> payload = Map.of("data", data);

        boolean handled = payDunyaPaymentService.handleIpn(payload);

        assertThat(handled).isTrue();
        verify(paymentSettlementService).settleSuccessfulPayment("PD-12345");
    }

    @Test
    @DisplayName("Webhook IPN PayDunya : Rejet immédiat si le hash SHA-512 est invalide")
    void handleIpn_InvalidHash_Rejected() {
        when(payDunyaConfig.isConfigured()).thenReturn(true);
        when(payDunyaConfig.getMasterKey()).thenReturn("secure-master-key");

        Map<String, Object> data = Map.of(
                "hash", "invalid-fraudulent-hash",
                "status", "completed",
                "custom_data", Map.of("reference", "PD-12345")
        );
        Map<String, Object> payload = Map.of("data", data);

        boolean handled = payDunyaPaymentService.handleIpn(payload);

        assertThat(handled).isFalse();
        verify(paymentSettlementService, never()).settleSuccessfulPayment(any());
    }
}
